# HUD lessons

HUD elements, their size, position and scale, the HUD editor, the dungeon map painter, bars and readouts, and HUD cost.
Problem, then fix; verified only. Part of the GUI lessons: [LESSONS-GUI.md](LESSONS-GUI.md) (drawing cost, text, world
rendering); the mod menu is [LESSONS-MENU.md](LESSONS-MENU.md).

## Where a HUD element draws

- **A `HudElement`'s `render()` is not always where it draws.** For `croesus_start_button`, `experiments_start_button`,
  `rng_meter_ranking`, `storage_overlay`, `inventory_hud` and `custom_scoreboard`, `render()` is ONLY the HUD editor's
  preview; the real pixels come from a container-screen or Fabric HUD layer elsewhere in the feature, and
  `etherwarp_waypoints` never draws (`isVisible()` is hardcoded false). Anything that needs "was this on screen" goes at each
  feature's own draw site: that is `hud/HudSeen`, and why `isRelevantNow` was split into `isEnabledInSettings()` (the
  toggle) plus the draw stamp - the single predicate had drifted from the render path in four places (Split Timers' tested
  `isInDungeon()` and its `render` did not).
- **One wrapper around every HUD layer, put on as it is registered.** Fabric's `HudElementRegistryImpl.addFirst/addLast/
  attachElementBefore/attachElementAfter` each take exactly one `HudElement` (javap, fabric-rendering-v1 25.3.3 and 27.2.0,
  identical), so `util/mixin/HudLayersMixin` (`@ModifyVariable` at HEAD, `remap = false`) hands every layer, this mod's and
  any other mod's, to `hud/HudLayers`; no draw site changed. It skips them all while `BazaarHud.hidesHud()`, opens the
  `HudTextCache` scope for ours, and catches a throw from ours (Fabric calls the layers bare, so one would end the game):
  the layer rests and is tried again (`DrawFailure`). A `replaceElement` function of ours goes through it too, and while it
  fails Minecraft's own element is drawn. Testkit 485 adds two probe layers (one
  last, one after MISC_OVERLAYS): ~120 draws in 20 ticks with no screen, 0 with the Bazaar open and the gate on, ~120 with
  it off, over the menu-less screen and over a reskinned chest.
- **A new movable HUD element only draws in game if its id is in `HudInGameRenderer.UNDRAWN_ELEMENT_IDS`.** Registering it
  with `HudElementRegistry.register` puts it in the HUD editor and nothing more. Advanced Position, Blink's line and the three
  pre-2.0 mining HUDs (2026-11-01, caught by testkit 1101-mining-commissions/-ability asserting `HudSeen.drawnRecently`) each
  shipped or nearly shipped missing from it. Add the id there and have a test assert the element was drawn.
- Layer order and the in-game screen dim are in [LESSONS-GUI.md](LESSONS-GUI.md) ("Fabric's `addLast` HUD layers draw ABOVE
  an open in-game screen's dim").

## Size, position and scale

- **HUD scale has one source:** `HudElementRegistry.resolveScale` = the element's own `HudConfig` scale times the global HUD
  Scale (Home tab, `globalScale` in `killer560smod-hud.json`) times Auto Scale (`hud/AutoScale`, via
  `HudConfig.getEffectiveGlobalScale`). The HUD editor scrolls and saves the OWN scale and draws at the product. A draw site
  that skips `resolveScale` silently opts out of every scale (three Gui mixins - Ability Timers, Dungeon Info, Etherwarp
  Waypoints - did until 2026-10-04). SAVED positions are baseline units drawn at `saved * factor`, so a draw site that reads
  `HudConfig.getPosition` directly instead of `resolvePosition`, or saves a drag without `HudElementRegistry.toSaved`, lands
  in the wrong place on any monitor but 2560x1440 / GUI 3.
- **Never write a SCREEN position into HudConfig.** The Custom Scoreboard's the reference snap stored its screen x there, read
  back `x * factor` on the next frame, took the mismatch for an Edit HUD drag and switched the snap off for good, so the
  board sat at `x * 0.8` (228 px in from the right edge on 1366x768; testkit 1661/1667). An element that must hug an edge
  keeps its own anchor and serves it from `layoutPosition()` (`HudElement.keepOnScreen` / `storeEditorPosition` also make
  Edit HUD clamp and hand the drop back to it).
- **A HUD element's `width()` must be in the registry's unit, and the HUD editor saves on a zero-pixel click.**
  `HudElementRegistry` defines on-screen size as `width() * HudConfig` scale, but the Storage Overlay's `defaultX()` centered
  against `width() * its own slider scale` and its render pose used a third combination, so the clamp, the editor box and the
  panel measured three different panels. A clamp cannot rescue a panel *wider* than the screen (it only picks which columns
  to hide), so `gridWidthLocal()` drops columns until the grid fits. `HudEditorScreen.mouseReleased` persists a position for
  any press-release on a box, drag or not, and a saved position is never re-clamped: one click while the window was briefly
  854x480 froze `storage_overlay` at `x:0` at 2560x1441, and deleting the entry lasted only until the next stray click. The
  Storage Overlay is therefore unclampable by a saved x: its x is not a saved value at all - `layoutPosition()` returns the
  center every frame and only the saved y is honored (testkit 453, six window/GUI sizes with a saved x 0).
- **`width()`/`height()` must measure the SAME lines `render()` draws** (one `lines()`/`layout()` method both read, sizes
  via `hud/HudText`): fixed guesses left 20 of 50 boxes more than 3 units off (Split Timers +70, Autopilot -76); testkit
  390-ui-hud-boxes checks every element. The Superpairs Overview (doc-etable, 2026-11-01) broke it again with a fixed
  `170 x (4 + 9 lines)` box around an 8-line, 190-wide preview (testkit 394); fixed by measuring the preview list. Centered elements (Room Alerts, blood camp popup) keep a fixed box, since their
  center is the anchor and a hugging box would move the text.
- **A right-anchored HUD box drawn from a rounded x drifts.** The Custom Scoreboard's right wall was `round(x) + width *
  scale`, so at a non-integer drawn scale (Auto Scale makes nearly every real one so) it moved up to a pixel whenever the
  width changed, and a Min Width box's text right end moved by the slack (testkit 1668). Draw it shifted by
  `round(w * scale) - w * scale` (`anchorShift`) with the text block against the wall (`blockOffset`); the hover layout uses
  the same shift and block.
- **A layout that places HUD elements must not write their saved positions.** Health and Mana Bars' Predefined layout
  (`playerstats/StatLayout`) answers `HudElement.layoutPosition()`, which `resolvePosition` returns before any saved
  position, and the HUD editor skips `setPosition` for those elements; switching back to Custom draws every bar on its old
  pixels (testkit 407). Edit HUD has no buttons (they took clicks beside the hotbar; its options are in Home's HUD Editor
  section) and the bars have their own editor, `HudEditorScreen.forBars`, which since barsedit-1104 carries a settings panel
  (`hud/BarsSettingsPanel`): the menu tab's own widgets (`HealthAndManaBarsTab.editorWidgets`, no copy), Right/Left/Hidden,
  ending above any bar in the lower half under it and starting below any in the upper half (testkit 896 drags a bar's
  edge at y 111 under the default Right panel), a click on it never grabbing a bar. A row that rebuilds the page only sets
  a flag; `tick()` rebuilds once no drag is held, so a widget list never changes inside its own click. Testkit 1104-ui-barsedit-panel.
- **Defaults at x 10 pile up in the left column.** At 1920x1080 GUI 2 (960x540 GUI px) the chat is x 0-330, y 410-500
  (320-500 open), the Split Timers start at y 240, and twenty other defaults sit at x 10, so the F7 HUDs drew over chat,
  each other and the Split Timers (killer560's screenshots, 2026-11-02). The F7 boss HUDs now default to a right column
  (`hud/F7HudSlots`: screen width - 170; Tick Timers y 56, Maxor/P3 Status y 98, Team Melody y 350 under the vanilla
  sidebar). A default computed from the live screen width is fine: `memoisedClamp` keys on the raw default. Testkit
  1102-logic-f7hud-slots checks the boxes.
- `Map.getOrDefault` EVALUATES its default eagerly: `HudConfig.getPosition` allocated a throwaway `int[2]` on every call
  even with a saved value, about 110 allocations a frame across the HUD.

## HUD editor

- Mouse cursors: `GuiGraphicsExtractor.requestCursor(CursorType)` during `extractRenderState` sets the window cursor for that
  frame (javap both versions). `CursorTypes` has only the straight resize arrows; the diagonals come from
  `CursorType.createStandardCursor(GLFW.GLFW_RESIZE_NWSE_CURSOR, name, fallback)` (LWJGL 3.4.1 / GLFW 3.4), created lazily
  on the render thread. Testkit 399 reads `pendingCursor` and the window's `currentCursor`.
- Opening a screen over a container is safe to come back from: `AbstractContainerScreen.removed()` only runs
  `menu.removed(player)`, which drops a cursor item client-side and sends nothing (javap 26.1.2), so the server's menu stays
  open and `setScreen(container)` restores it. Edit HUD does this and refuses with an item on the cursor.
- A pinned `FolderTab` section (always open, no header) is never in `expanded`, so `findListeningKeyCaptureTab` did not ask
  it and Home's "Edit HUD Keybind" sat on "Press any key..." forever. Pinned sections are checked first. (The Edit HUD key
  opening the editor while being bound is the typing lesson in [LESSONS-GUI.md](LESSONS-GUI.md).)

## Dungeon map painter

- **A deduction is only as legit as its inputs.** `livemap/MapInference` (mapinfer-1105) completes shapes, fills blank slots
  and forces doors from the grid, but on the map item map (`MapPainter.hideUnrevealed()`) it must read only what that map
  draws: unrevealed groups count as unseen, names only from `identityRevealed`, a gap beside an unseen tile from the map
  item byte, and no "every blank slot is a room" fill (it turned the whole floor into "?" before the map item was read).
  Test text floors: check `'x'` before the `a-z` room letters, or the empty tile reads as room 23 (a vacuous door).
- **One scanned tile settles its whole room** (predict-shape-1228). Its core names the piece, 16 blocks round it the turn
  (`livemap/RoomPieces`, table from `tools/room-piece-points.py`; run that again after a room is re-captured). All 142 tiles
  of the 47 larger rooms settle alone. `LiveMapFeature.addKnownShapes` puts the unscanned tiles in the room group, so every
  footprint reader has them; whatever aims at blocks takes `DungeonLayout.scannedTiles`/`aimTile`, as theirs are not loaded.
- **Which painter drew it?** With Funny Map on, the Dungeon Map is `MapPainter` plus `MapInference`, and
  `PredictedRoomsPainter` (Predictive Rooms, Special Room Guess) draws nothing (`PredictedRoomsPainter.shown()`). His 11-05 F7
  shot (five gray "?" tiles on the top row, a darker Pipes tile) was MapInference's full-floor rule and its darkened shape
  completion, not Predictive Rooms (mapq-1105). Read his config's Funny Map before blaming a painter. Since mapq-1105 (killer560:
  "dont show those question mark rooms", "just have it as the same color as the rest of pipes") inferred rooms and doors take
  the room's/door's own color, the full-floor "?" rule is gone, and Predictive Rooms leaves its unsure tiles blank (testkit
  1105-logic-mapq-*). Hypixel's own unopened "?" rooms and the Special Room Guess strips stay.
- **Every painter that names a tile asks `MapPainter.drawnGroupAt` first** (map-names-1129). Three painters write names
  (`MapPainter.labels`, `drawReportedLabel` for party reports, `PredictedRoomsPainter`), and the last two only knew the
  scanned room groups: a report is ONE tile of its room (his own report came back anchored on the far tile), so a tile
  `MapInference` had already painted as Cathedral or Crypt got a dimmed box with an orange corner and a second, small
  "Cathedral ?/8" / "Crypt ?/5" (his 11-29 12:40:51 AM shot, "why does the map look goofy"). A reported room is not
  drawn on a tile the map draws, its name is dropped when one of the map's own rooms carries it, and
  `PredictedRoomsPainter.alreadyNamed` counts inferred tiles. Testkit 1129-logic-map-names-onename (his floor).
- **A name goes by everything that paints its room, not by the room group alone** (map-names-1128). Before a run starts
  the world scan fills the floor in over about ten seconds; `MapInference` paints a room's missing tiles from its database
  shape at once, but `MapPainter.drawnLabelBox` centered the name on `group.tiles`, so Skull (one tile of two), Deathmite
  (two of three) and Atlas (top row of its square) were named off-center on rooms already drawn whole (his 11-28 8:18:32 PM
  shot; map-names-prestart-1126 read the same thing as "the scan is slow" and rebuilt shape completion beside the existing
  one). The label box now adds the tiles `MapInference.current()` gives the group, and the leap menu map draws the
  inference too. To read such a screenshot, match it against the log's `[MapInference]` line of that second as well as
  `Map cells:` (testkit 1128-logic-map-names-inferred replays that floor).
- A marker outline drawn as one-unit side strips per row is not an outline: the back edge had none and the tip rows were
  all edge, so only 69% of the old map arrow's edge was dark and the green arrow vanished on the green Entrance (testkit 395).
  Draw a solid outline shape one unit bigger UNDER the fill (`MapPainter.outlinedTriangle`): 100%, 15.3:1.
- **A setting that only touches a state the painter never draws does nothing.** Darken Unexplored multiplied only rooms in
  `STATE_UNDISCOVERED`, exactly the rooms `LiveMapHudElement.renderMap` skips, and on the cheat jar every world-scanned room
  was promoted to DISCOVERED first ("Darken Unexplored does not work"). `MapPainter.unexplored` decides from the map item's
  own tile states; testkit 1015-sim-map-item-only reads the drawn fill at Darken 0 and 0.6.
- **A blood door has a room on both sides.** `MapPainter.unopenedBloodRoom` took any unopened room touching it, so the room
  it is reached from was grayed as the blood room too. The Blood Room is the dead end: the blood door must be its only door.
  Funny Map painted a not-yet-scanned unopened room in the regular map's gray; it is its own color darkened now (testkit
  1018-map-unopened-funny/-blood).

- **The Moonglade Beacon widget gives whole minutes, never a time of day** (logger sessions 11-22..24: "Cooldown: AVAILABLE" 223 times, "Cooldown: 9m/8m/7m/6m"; stat lines sit between the header and Cooldown). `BeaconReadyAlert` shows "~7m" until the minute drops once (the flip is exactly N minutes from zero), then counts seconds in one cached string per second; nothing is remembered across a world change (testkit 1125-menu-beacon-hud). The text is drawn in the world over the beacon block (`BeaconReadyAlert.render`, found by `BlockScan` for a BEACON block within 96 blocks every 5 s, logger session 20261124-123431: the real beacon is a block at -688,128,65 that the server re-sends when its menu opens), not a HUD element (killer560 11-25: "the beacon should not have a draggable timer"); the old `beacon_ready` HUD position in hud config is simply never read.

- **A new HUD element id must be added to `HudInGameRenderer`'s `UNDRAWN_ELEMENT_IDS` (the set it draws, despite the name).** `beacon_ready` was registered, enabled and had the right text, yet never drew; a text-state test cannot see that. Assert a real frame drew it (`HudSeen.drawnRecently` plus the last drawn string, testkit 1125-hx-beacon-hud-draw).

## Bars and readouts

- `RenderSystem.setShaderColor` does not exist in 26.1.2, so there is no global color multiplier and item textures cannot
  be tinted. A translucent black quad over the Inventory HUD can only darken (every Opacity step below 100% put a black box
  over it, 2026-10-18), and a darker one is no replacement: Opacity fades the panel/outline/slots only, 0 still hides the
  panel, and the items are never dimmed.
- **A Unifont glyph's pixels are half a text unit.** The ♨ Vitality icon outlined like the bar number (one whole unit) was a
  black blob; it is outlined by one glyph pixel (half a unit) and scaled so a glyph pixel is whole screen pixels
  (`BarPainter.drawGlyph`).
- The action bar's stat segments are stripped by `CustomScoreboardGuiMixin` via `PlayerStatsFeature.actionBarReplacement`,
  which re-sends the rest under a re-entry guard, never by blanking the action bar there.
- **Hypixel's sidebar owner is one INVALID format code** ("§i", "§p", "§s"; prefix = the first 16 characters, then owner,
  then suffix), and `stripFormatting` only removes valid codes, so a "drop the owner when it strips blank" test kept it inside
  every number crossing character 16 ("Copper: §c114,25§i0" read 11,425). Judge visibility as the renderer does: '§' plus ANY
  next character is invisible (`ScoreboardData.hasVisibleText`; testkit 1311's Hypixel-shape block).
- **The player's own tab-list latency is not a ping on Hypixel.** `PlayerInfo.getLatency()` always said 1 ms.
  `util/PingTracker` measures a round trip with vanilla's ping request / pong pair (the F3 ping chart's packets;
  `ClientPacketListener.handlePongResponse` runs on the Netty thread, javap both versions), only while something shows it
  (testkit 724 follows an injected 200 ms). Blood Camp, Auto Routes, AP3, Terminal Protection and Auto Debuff had compensated
  with that ~1 ms; they read `PingTracker.automationMs()` (median of the last 5 pongs, tab value until the first) and keep it
  requesting while on (testkit 791-796).

## HUD cost

- **Most of a text HUD's per-frame allocation is vanilla's glyphs, not the mod's strings** (PerfProbe, testkit 95-perf-hud):
  Score Calculator 13,375 B with its lines rebuilt every frame, 11,712 B cached; Advanced Position 7,607 vs 7,476. Caching
  saves the String.format/concatenation time, not the ~70 B per drawn character `GuiGraphicsExtractor.text` costs.
  `Font.width` of a string with `§` codes builds a `Style` per code: Advanced Position's width() was 1,600 B a call until
  memoized on the line array.
- **`HudElementRegistry.drawAt` resolves the position, scale and pose BEFORE the element's render finds its feature off**,
  about 2 us per element per frame; Health and Mana Bars' Predefined layout was built every frame with the feature off (20 us,
  2 KB). `HudInGameRenderer` skips an element whose `isEnabledInSettings()` is false (its sixteen renders gate on that same
  setting - check a new element's before adding it to that list) and draws no stat readout while the feature is off
  (95-perf-features). Other `drawAt` callers still pay it. The Auto Clear and Autopilot status lines are one `AutoStatusHud`,
  which builds its text on the client tick only when it changed and returns before `drawAt` when there is nothing to show.
- **A HUD element's render-state elements can be replayed on a later frame** (`livemap/MapDrawCache`): hand the same
  `ColoredRectangleRenderState`/`GuiTextRenderState` objects to `GuiRenderState` again, through the same `add*` calls in the
  same order, and they layer exactly as a fresh draw (a text state keeps its glyph layout, so drop the cache on
  `FontSet.reload`). Record only the OUTERMOST call: recording every hooked call put each element in twice (95-perf-livemap
  verify: "count 30 vs fresh 15", 2406 stale frames); counting depth fixed it (0 of 2817). The key must be every input
  compared exactly; the verify mode (paint afresh unsubmitted, compare) finds a missed one, and the paint count found
  Predictive Rooms bumping its version every tick (the map repainted every tick under ALL ON).
- **A HUD fed by a FeatureBits-gated tick keeps its last lines after the switch goes off.** The tick stops with the switch, so
  nothing clears the cached lines; Boss Health showed "Bonzo 250k" with the feature off (testkit 1025-bosshp-f1-gate). Gate the
  READ on the switch (`currentLines()` returns nothing while it is off), not only the refresh.
- **A new HudElement registered with `HudElementRegistry.register` is only movable in the HUD editor; nothing draws it in game**
  unless its id is in `HudInGameRenderer.UNDRAWN_ELEMENT_IDS` (or it has its own draw path). Advanced Position, Blink and the
  Quiz Timer (2026-11-01, 1101-pz-quiz: 0 frames drawn) all shipped missing from it at first. Add the id with the element, and
  have a test count real draws.

- Scoreboard in the Bazaar (bzscore-1104, killer560: "dont hide my scoreboard in the /bz menu"): the Bazaar gate wraps every Fabric HUD layer and its backdrop covers deferred ones, so the Custom Scoreboard layer is `HudLayers.Ungated` and draws nothing while the Bazaar is on screen; `BazaarView` calls `CustomScoreboardFeature.drawOverBazaar` right after its backdrop (Hide In Menus does not apply there; with Custom Scoreboard off it draws vanilla through a mixin @Invoker on Hud.displayScoreboardSidebar) and fits the panel beside the returned box (panel keeps its spot when under 400 wide is left). The view canvas is Auto Scale's, so the board is drawn with the scale undone and its box converted back. Testkit 1104-menu-bz-scoreboard (hx session).

- Font.width(String) must measure what prepareText(String) draws (sbwidth-1105): vanilla misreads the name changer's §x hex escape (each hex digit is a legacy color that resets bold), so a bold orange own name measured narrower than it drew and the Custom Scoreboard box clipped the line; NameChangerFontMixin now measures a replaced string through NameColor.iterateFormatted. Testkit 1671-hx-sb-name-width (hx session) measures the drawn sequence.
- Test order leaks config (predgray-1105): 1101-map-predicted-gray failed in a batch with "map agreed ... after -1" and no name drawn on any first room, not just Supertall. Cause: the 1013 mimic case left Funny Map ON, and Funny Map hides Predictive Rooms and makes `hideUnrevealed()` false, so `PredictedRoomsPainter.alreadyNamed` stays true. The mod was right; the cases now pin/restore Funny Map. A case that depends on a LiveMapConfig switch must set it itself.

- Tick Timers over the Spirit Leap menu (leaptick-1106, killer560: "in a leap menu i should still be able to see everything tick timer related"): the in-game HUD layer sits under a screen's dim and skips while a menu is open, so the leap menu's own afterExtract (the overlay's callback, or one registered for the plain chest menu when the overlay is off) calls `HudInGameRenderer.drawOverScreen`, which draws only the OVER_LEAP_IDS elements (Tick Timers, Mask Invincibility, Livid, King Relics, Maxor crystals, Split Timers) with `HudVisibility.overScreen` letting their hidesHud gate pass. leaphud-1108: `lag_display` (Performance HUD: TPS, ping, FPS) is in OVER_LEAP_IDS too; the cause of every hidden HUD there is `HudVisibility.hidesHud()` (any non-chat screen) plus the HUD layer sitting under a screen's dim. Testkit 1108-leaphud-lag compares screenshots with the element on and off. Testkit 1106-leaptick-overlay/-plain (a HudSeen stamp dropped with the menu open, then set again; Necron countdown falls).
- Fiesta Flask Timer (fiestaflask-1116, killer560 11-16): the wiki says the flask lasts 60 minutes but PAUSES outside a Mining Fiesta, so a plain wall-clock countdown would be wrong; `miningqol/FiestaFlask` counts only while a tab or sidebar line names a Mining Fiesta (setting Pause Outside Mining Fiesta, default ON). Unproven on Hypixel (check the `[FiestaFlask]` lines it logs at each drink): how the effect shows (chat, tab, action bar), whether the tab carries a time, a second drink's refresh rule, logout, and the Mining Fiesta tab/sidebar wording. The start is the use packet plus the held stack shrinking within 40 ticks, never the click alone. Testkit 1116-fiestaflask-timer / -click (hx session).

- Dead mob outlines (deadbox-1112, killer560: a red box stayed where a Glacite Walker died): Commission Mobs, Golden Goblin, Powder Ghast, Mob ESP and Ghost ESP drew boxes from id lists refreshed every few ticks (Commission Mobs every 4), so a mob with health 0 (death animation) was still boxed for up to 4 ticks. Every outline renderer reads the entity through `WorldRenderUtils.boxable(e)` (not removed, not isDeadOrDying) at draw time. A new mob outline must use it. Testkit 1112-mining-mob-deadbox kills four goblins 0..3 ticks apart from the refresh (one kill alone missed the window and passed on the unfixed jar).

- Puzzle HUD stale rows (puzzlehud-wrong-1118, killer560 11-18: HUD showed Puzzles 0/5 with Boulder and Lower Blaze, the tab said "Puzzles: (3)" with three "???" rows and the map held three puzzle rooms): Funny Map seeds the HUD from `LiveMapFeature.identifiedPuzzleNames()` every poll, and the HUD's tick runs before the map's own reset on the world-change tick, so the previous run's rooms were seeded into the fresh list and never left (seeds only ever added). `seedFromMap` now drops a seeded name (clock still 0) that the map no longer lists. Testkit 1118-puzzlehud-stale (hx session) reproduces his five rows on the old jar.
- Interactive Map click on a predicted room (mapclickpred-1118): Predictive Rooms tiles are drawn from `RoomPredictor` with no scan, so they own no room group and a press on one (or on the strip joining it) acted as a bare cell. `LiveMapFeature.mapCellAt` now returns the room's nearest SCANNED tile for any cell the prediction draws (its certain tiles, and a strip with a certain tile each side), so hover, press and Go share the one resolver; a predicted room with no scanned tile still has no room to go to. Testkit 1118-logic-mapclick-predicted (logic suite; floor from MapInfer1105Cases.PIT, prediction seeded in RoomPredictor.PREDICTIONS).
- HUD editor over a container (rngrank-double-1118, killer560 11-18: the RNG Meter ranking looked garbled): the editor draws its parent container with extractRenderState, which runs the container mixins, so an overlay drawn from the container pass (RNG Meter, Superpairs, Start ETable / Start Croesus, ContainerOverlayElement.draw) painted its live panel and the editor then painted the element on top. Rule: such an overlay skips its pixels while `HudEditorScreen.drawingParent` is true (it still marks itself seen); the editor draws the element once, with the live lines when it has them (RNG: `liveInEditor`), else the sample. A new container-pass overlay needs that guard. Testkit 1118-rngrank-double (hx session) counts liveDraws / editorDraws.
- Garden Copper / Sowdust readers (gardencopper-1124, AGreenMan 11-21 and 11-23: his Copper never showed, his reports never held a Garden sidebar, so the cause is not proven): the sidebar pattern takes symbols before the label and values like 1.2k (ScoreboardPattern.currency), the tab line may be indented (ScoreboardData.tabLineGroup), the line shows whenever ANY source has a value whatever the island reads (ScoreboardEntry COPPER/SOWDUST showIsland), ChunkedStat.remember keeps the last read value for the Garden (same world only, never outside it), the island is also Garden from "Area: The Garden" or a sidebar "The Garden", and readers.txt prints the last value read with its time and island. Testkit 1124-ui-gardencopper.
- Puzzles HUD "1/6" with five puzzles (puzzle-count-1of6-1126): the map's room name ("Higher Blaze"/"Lower Blaze") and the tab list's ("Higher Or Lower") differ for the blaze puzzle only, and `seedFromMap` keyed the map name, so the solved tab row and an unsolved map row both stayed. Every map-to-tab name goes through `ScoreCalculatorFeature.tabPuzzleName` (the sim tab list too). Testkit 1126-puzzlehud-tabnames. Progress HUD plan rows are now cached per plan, shown second and first-room progress, not rebuilt every frame.
