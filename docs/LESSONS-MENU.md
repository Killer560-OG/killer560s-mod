# Mod menu and main menu lessons

The mod's own screens and menu (layout, rows, sliders, tooltips, themes, animation, cards) and the painted main menu.
Problem, then fix; verified only. Part of the GUI lessons: [LESSONS-GUI.md](LESSONS-GUI.md); HUD elements are in
[LESSONS-HUD.md](LESSONS-HUD.md).

## Mod screens: scale, input and layout

- The mod's own screens are laid out at `guiSize / factor` and drawn under a pose scale (`hud/mixin/AutoScaleScreenMixin`);
  every GUI mouse coordinate, drag deltas and the render mouseX/Y included, passes through the static
  `MouseHandler.getScaledXPos/YPos(Window, double)` (javap both versions), which `AutoScaleMouseMixin` divides. A mod screen
  takes its size from `this.width/height`, never `getWindow().getGuiScaledWidth()`, and reads the mouse from its event
  arguments, never `mouseHandler.xpos()`. Container reskins are not mod screens (see [LESSONS-GUI.md](LESSONS-GUI.md)).
- **A one-unit grid on a mod screen is not even.** A mod screen's GUI unit is guiScale x Auto Scale screen pixels (2.25 at
  1920x1080 GUI 3), so the map designer's 1-unit lines came out 2 and 3 px wide and its cells 112 and 113 px apart (testkit
  75-sim-designer-grid). Anything that must line up to the pixel is laid out in its own whole-pixel unit
  (`SimMapEditorScreen.layoutGrid`: pose scaled by `gk / pixelsPerUnit`, `gk = round(pixelsPerUnit)`), mouse hits mapped
  through the same numbers.
- In the mod menu a drag is delivered only to the widget that took the PRESS (`ContainerEventHandler` routes `mouseDragged`
  and `mouseReleased` to the focused child, javap 26.1.2), and every change rebuilds every widget. So a reorderable list is
  ONE widget with its scroll kept outside it (`gui/DragListWidget`), not a widget per row. `ModScreen` scrolls the page on a
  wheel turn before any child sees it; a widget that scrolls itself implements `gui/WheelTarget`.
- **Two mod-menu rows on one rectangle look like the top one and act as the bottom one.** ModScreen's content pane draws
  children in order (last on top) but gives a press to the FIRST under the cursor. Breaker Aura's `y += 20 ... y -= 20`
  side-step left Cooldown on Side Reach's rect and Auto Swap on Multi Break's, so dragging "Cooldown" moved Side Reach.
  Testkit `386-ui-sliders` checks every tab, toggles flipped, for overlapping rows.
- **A hand-drawn card under real buttons in a menu page is a `gui/PaintedPanel`** (Profiles page): because the content pane
  presses the FIRST child under the cursor, the card is `active = false` (its `mouseClicked` declines and the press falls
  through) and `hoveredChild` skips it when a real widget sits on it, or the buttons lose their tooltips. (Its name box's
  shadow is in [LESSONS-GUI.md](LESSONS-GUI.md).)
- **A themed text box is an unbordered EditBox inside the box you draw, so widen its hit area.** Unbordered, vanilla draws the
  text at the box's top-left and only that line takes clicks; `AbstractWidget.mouseClicked` asks `isMouseOver` (javap
  26.1.2), so `gui/ThemedEditBox` overrides it with the drawn well.
- **A table column sized by a fixed number overlaps the moment its heading grows.** Load a Room's columns were 30-64 units,
  and "Crypts ▼" (the sort arrow adds a space and a glyph) is 44 against Crypts' 34. `SimMenuScreen.columns()` measures
  each heading with either arrow and every listed cell, keeps 8 units between columns, gives Name the rest with "...", and
  drops whole columns before anything can touch (testkit 97-sim-menu-tidy).
- A field made lazy behind a getter must not be read raw anywhere else. `GreenTheme.gradient` became null-until-`gradient()`
  (d7bdc71e) while `background()` still switched on the field, so the first Green menu draw threw NPE and the themed main
  menu turned itself off for the session. Grep the class for the bare field.

## The menu (Option A): tabs, rows and drawers

- **The Option A menu draws the tabs' own widgets as rows, centrally.** `SettingsButtonWidget`, `ThemedSliderButton` and
  `RangeSliderWidget` take the row look (label left; switch, value pill or track right) only while `ModScreen` is the screen
  (`SettingsButtonWidget.inMenu`); every other screen keeps the plain box. The look is read from the message:
  `"Label: ON/OFF"` is a switch, a `cycling(...)` button a pill, `"Label: value"` a chip, `▶/▼` a section header, anything
  else a raised button. A tab never needs to know.
- **The menu builds every tab off-screen** (card switches, the on/total counts, the search), so a one-shot flag a tab
  consumes in `buildWidgets` is eaten by whichever build runs first: `TranslateTab.openPickerOnNextBuild` (`/language`)
  opened the picker in a throwaway build. The real drawer is built first on open, and the Basic/Advanced strip's room is
  learned from that real build.
- **Never find a menu tab by its top-level index.** A testing build's `TestingMenu.arrange` moves every untested tab into
  Untested, Profiles included, so Home's Profiles button (`indexOf(ProfilesTab.class)`) did nothing there. Open the leaf from
  `allLeaves()` with `openFeature(leaf)`: a page normally, a drawer in Untested (testkit 948).
- **A mod-menu tab's buttons act on the config object they were built with.** Health and Mana Bars' lambdas capture
  `PlayerStatsConfig.getInstance()`, and `PlayerStatsConfig.load()` (a profile apply) replaces the instance, so until the tab
  rebuilds a press changes the old object (testkit 893: Bar Style "did nothing" after a reload).
- **The drawer never shows a card's single switch row** (offbanner-1209): `ModScreen.buildContent` drops the row `masterToggles` names when it is alone on its line, and while the feature is off adds the `PaintedPanel` banner ("OFF: these settings do nothing") and a Turn on button (`pressDrawerMaster`) and lists the built rows in the pane's `dimmed` set (drawn at 40% through `MenuAnim.pushFade`, still clickable). Several independent switches (Dungeon Queue) stay as rows; their banner shows only while all are off and they are not dimmed. A testkit case that pressed a drawer's switch row presses `pressDrawerMaster` or Turn on instead; off-screen builds (`buildWidgets`, `FeatureCards`, search) still have the row. A tab that returns early while off shows only the banner.
- **A drawer can leave out its card's switch row.** `InventoryThemeTab` builds the switch but never adds it to the widget
  list and returns it from `masterToggle`/`masterToggles`, so the card and the drawer title still flip the setting
  (killer560: "if the setting itself is on then that is on"). Nothing reading a drawer's first row may assume it is the switch.
- **A narrow drawer stacks side-by-side rows** (`ModScreen.stackRows`): only a line made purely of setting rows sharing one y,
  with nothing else overlapping it, is stacked full width, and everything below moves down by the same amount; a line with a
  text box, a preview or a list keeps its layout. A half-width row with no partner (hidden, like Door Keys' Show Tracer with
  the tracer off, or never planned, like Names Holding Leap) takes the drawer's full width, stacked or not (`widenLoneRows`;
  testkit 1015-ui-switch-align sweeps every drawer with each switch flipped).
- **The menu "remembered" its drawer, but Escape closed the drawer first,** so the menu could not be closed with a drawer
  open from the keyboard. Escape closes the menu and the X closes the drawer (testkit 942/986).
- `ModScreenDriver`'s merged layouts (a group like Secrets or Puzzle Solvers) only take real screen clicks on the drawer
  opened last, so 806 reports their cyclers as "single value"; 987 checks the pill halves on one drawer directly.
- **A card's description has to be written for the narrowest card.** The grid lays cards out between
  `FeatureCards.CARD_MIN_W` (104) and about 131 wide, so a card has 90 px of text: three lines (~38 characters) when its name
  takes one line, two (~26) when it takes two. The first sentence of the master toggle's tooltip (60-150 characters) was cut
  by `MenuStyle.wrap` with "..." on all 169 cards (testkit 1060). The long tooltip is the hover text (`FeatureCards.longDescription`);
  `FeatureCards.cardText` is the one place a card's text is laid out, and `autoCut()` lists any tab the menu had to trim,
  which 1060 requires to be empty. A new tab needs a blurb in `CardBlurbsData` (or `cardDescription()`). The count is pixels, not
  characters: "Shows what Pickobulus breaks." (29) was cut on a two-line-name card where "Hides mithril you don't need." (29)
  fit (uifix-1102); the eight doc-rng/doc-mining cards shipped with none and were all cut.

## Sliders

- **A restyled slider must map the mouse onto the track it draws.** `AbstractSliderButton.setValueFromMouse` is private and
  maps the WHOLE widget width (`getX() + 4`, `width - 8`; javap both versions), so a row whose track is its middle third put
  the knob a third of a row from the mouse. `ThemedSliderButton` overrides `onClick` (super for the drag flag, then
  `setValue` at the track) and `onDrag`, from the same `trackRange()` its drawing uses.
- **A slider's knob position must come from what was SAVED, not from the mouse.** 160 menu sliders each round in their own
  `applyValue` (whole numbers, steps of 25 or 50k, tenths, a list) and none told the widget, so 186 knobs rested between two
  values (testkit 1598). `ThemedSliderButton.setValue` (vanilla's mouse and key paths both call it) asks
  `ModScreen.twinSliderValue`: the tab is built again off-screen and the same row's constructor turns the saved setting into
  the knob position, used only when its text matches. A slider must save what its label says: the sweep found a label
  showing the unsnapped drag ("Width: 0.51x" saved as 0.50) and Turn Speed and Timer Text Scale storing more precision than
  they show.
- **A widget that resizes the screen it sits in can stay live if the drag is handed over.** HUD Scale sizes the mod's
  screens (`AutoScale.menuFactor`), and `AutoScaleScreenMixin` relays a screen out when its factor changes, rebuilding every
  widget, the dragged slider included. The slider keeps its press-time track in WINDOW units (`ThemedSliderButton.LiveDrag`,
  layout x times the applied factor) and `ModScreen.resumeLiveDrag` re-focuses the rebuilt slider, so the menu follows the
  drag without the value feeding back through the moving track (testkit 985; the small test window snaps every HUD Scale
  under 100% to one factor, so 985 measures at 1920x1080). ModScreen's sidebar does not scroll, so the menu factor is capped
  where the layout canvas stays 430 tall (at 280 the sidebar ran out of the panel at HUD Scale 200%, testkit 615).
- The sim's /help screen looked "off" next to the other sim menus (killer560, 2026-11-18) because it was a hand-built
  fixed small panel with a flat title bar and plain striped list rows, while the designer, Previous Runs and Multiplayer
  are full-screen `roomsim/SimMenuNav` frames (title strip, raised left column with an accent-strip selected item, recessed
  content). A new sim screen is built on SimMenuNav (`drawFrame`, `SimMenuNav.Item`, `addBack` for Close at the bottom
  left) and only adds its own content; help pictures load through `gui/GuiImages` (WebP decoded on the IO pool, freed in
  `removed()`), never on the render thread (simhelp-polish-1118, testkit 1117-sim-help).

## Tooltips

- **Moving or renaming a setting silently orphans its scoped tooltip.** `SettingTooltips.describe` looks up
  `"<sub-tab name>/<label>"` first and falls back to the bare label, so a `d.put("experiments/set", ...)` entry stops being
  found when that button is built by another tab: no error, the hover text changes or disappears. Re-key the entry in
  `SettingTooltipsData` in the same session as the move. Category-scoped keys (`dungeon/mode`, `hud elements/scale`,
  `helpers/mode`) survived the category regroup only because `MenuCategories` remembers each tab's OLD category and the
  drawer looks tooltips up with it (`legacyCategory`); rename a key only if the text should change.
- **An unscoped key is the row's label alone, so a new label can take another row's text.** The per-solver rows were first
  called "Highlight Style"/"Highlight Through Walls"; "highlight style" was already Breaker Aura's bare key and Tic Tac Toe
  has a row of that name, so the new tooltip overwrote theirs. `grep '"<label lowercased>"'` in `SettingTooltipsData` before
  naming a row.

## Themes and palette

- **The menu's colors are one palette derived from five.** `MenuStyle`'s colors are mutable statics that `MenuStyle.use()`
  re-derives from the active `MenuTheme` (accent, panel, card, text, on-switch) whenever `MenuConfig.version()` moves, so a
  Custom set gets the same bevels, wells and hover shades as a preset; a panel above mid luminance switches on the light
  treatment (gray outlines, shadows at a third, no text shadow). A new piece of the menu takes its colors from those statics;
  a literal is a color the theme cannot change. Danger red and Discord/GitHub's own colors are the only fixed ones.
  `MenuStyle.use()` reads the open `MenuThemedScreen`'s `themeId()` through `MenuTheme.forScreen`, so every helper that calls
  `use()` gets that screen's palette.
- **A tab's `StringWidget` colors its own text** (§ codes, drawn through `visitLines`, left-aligned at `getX()`), so a light
  theme cannot reach it: the drawer pane draws section headings itself in the accent / cheat red, and on a light theme every
  other line too, with the washed-out codes (§7 §f §a §b §e) swapped for darker partners (`MenuStyle.lightReadable`).
  `ColorSwatch`'s square is a styled sibling, not a § code, so `getString()` loses it: the row reads the sibling's
  `TextColor` and paints the swatch.
- **A container reskin is not a MenuThemedScreen, so it sets its palette itself.** The Bazaar and AH reskins draw over a
  vanilla `ContainerScreen`, where `MenuStyle.use()` falls back to the menu's colors; they call
  `MenuStyle.use(MenuTheme.forScreen(id))` before reading the palette, and the next `use()` re-derives the menu's. Their
  frame is `ScreenChrome.frameTight`: the reskin keeps a 4-8 unit margin whose outer 6 units testkit 496 requires to be pure
  backdrop at Auto Scale 1.125, and a 3-unit shadow reached 2 pixel rows into it.
- **A per-screen or per-overlay Theme choice names a saved theme by a stable id and is listed live.** `ScreenThemes` offered
  the presets and ONE "Custom", so a saved theme never appeared, and a list captured when the tab was built would miss one
  saved after. A choice is `SAVED:<id>` (`MenuConfig.SavedTheme.id`, "T1"..., persisted; a file from before ids gets them in
  list order) and `ScreenThemes.choices()` is read when the button is pressed. Overlays over the game (`OverlayThemes`,
  setting "Menu Theme") use the same list, but "Default" means the overlay's own look and `OverlayThemes.of(id)` is null
  there; `MenuStyle.snapshot` derives a palette without changing the menu's statics. Testkit 1421 walks `OverlayThemes.ids()`.
- **One Theme per mod section.** A section's screens and overlays read and write the one choice stored under the section's
  id: `ScreenThemes.section` maps the ids that used to have a Theme of their own (`chest_profit`, `start_buttons` ->
  `croesus`; `experiments_start` -> `profit`; `leap_menu` -> `leaporder`) and `load()` moves an old saved choice to its
  section. A new part of a section gets a row in that map, not a second Theme button (testkit 1018-ui-theme-one-per-section).
- **Vanilla menus kept the old dark-and-orange look whatever the theme** because `mainmenu/MenuChrome` and `MenuWidgets` held
  it in `static final` colors. They are plain statics re-derived by `MenuWidgets.sync()` from the main menu's theme
  (`MainMenuLook`), checked at the top of every draw helper, so a theme change reaches an open pause menu on the next frame
  (testkit 1570: Back to Game 41,35,29 in Amber, 33,42,52 in Ocean, 231,229,226 in Light). Inside the mod's own screens they
  read that screen's palette instead; re-deriving `MenuStyle` there would repaint the mod screen's frame in the main menu's
  colors.
- **Every part of the mod matches the menu theme** (killer560, 2026-11-04: a Green theme must not show an orange Crystal
  Hollows map border). Chrome outside the menu (overlay and HUD borders, outlines, titles, chat prefix) that used to be a
  fixed amber literal wraps it in `gui/ThemeAccent.accent/light/dim/fill(amber)`: the literal comes back unchanged on
  Amber and as the theme's color (alpha kept) on any other, read from the version-cached `OverlayThemes.menu()`. Colors that
  mean something (rarity, zones, states, §6 game text) and player-picked defaults stay literal. Testkit
  1104-ui-themematch-audit counts amber literals per class in the jar and fails on a new class or a higher count outside its
  allow list; it reads SIPUSH as well as LDC, because javac pushes an ARGB value such as 0xFFFF8A1F (as an int -30177, which
  fits a short) with SIPUSH, and an LDC-only scan missed half the sites. 1104-ui-themematch-pixels checks the CH map border,
  the held-item edge and the dungeon map frame pixels under Amber and Green.
- **A light menu theme's accent is a dark color made for a light panel, so as text over the game or chat it fails** (lightcontrast-1108: Light's blue was 3.05:1 on dark chat, its hover 2.03:1; WCAG wants 4.5). Text drawn over the world, chat or a fixed dark box goes through `ThemeAccent.onDark(...)` (around `accent`/`light`): it lifts the color toward white until it reaches 4.5:1 against 0x202020, and is a no-op on Amber and every dark theme (checked on `OverlayPalette.light()`). Text on the menu's own light panel keeps the plain accent. Testkit 1108-ui-lightcontrast measures the chat prefix/value colors and the CH map header's drawn pixels under every light theme and checks dark themes are untouched. The menu's own pairs (accent, hover, text, dim on panel and card) are checked too; Light's accent was 4.40:1 on its panel and became 0xFF2A63A3 (5.08:1). The case also runs a Custom set started from Light. Nothing is known to be open; a new boxed or world-drawn accent text goes through `onDark`.
- **Color bands cut with `enableScissor` leave a gap under any non-integer scale** ("a line through Full Toggle"):
  `MenuStyle.gradientText` drew the text three times through scissor bands at 0/3/6/9, and the scissor rounds each band to
  whole pixels on its own, so at 1.5x (Profiles), or 1x/4/3x inside the HUD Scale pose, rows between bands drew nothing - one
  row at GUI 1, up to five at GUI 4 (testkit 1436: 20 of 40 draws, then 0). The whole text is drawn in the middle color
  first (136effd5). It is the only banded text in the mod; never split text by scissor without a full-text pass under it.

## Animation and frame rate

- **A UI animation must start when the input happened, not at the next frame that notices it.** A tween retargeted from the
  draw starts at that frame's time, so at 30 FPS a switch's knob ran 33 ms behind the same click at 300 FPS (testkit 1590:
  0.83 against 0.96 at 100 ms). `MenuAnim.input()` stamps clicks, keys and the wheel, and a change seen at the next frame
  starts from that stamp. Two draws at one clock value are one frame, or the stamp is lost.
- **`now - Long.MIN_VALUE` overflows to a negative elapsed time.** The "never started" sentinel made `progress()` return 0,
  so a fresh menu's cards drew at opacity 0 and every drawer row at 25% (found because 1594's per-frame allocation was 100 KB
  LOWER with Smooth than with Off: invisible text is never built). Guard the sentinel first.
- **A closing animation cannot keep the screen open.** Escape must hand the game its input at once (testkit 942/986), so the
  menu closes immediately and `MenuCloseFade` draws the closed ModScreen's picture fading over whatever is next (a HUD layer
  with no screen, `ScreenEvents.afterExtract` over one).
- **Out-of-world menus run at 60 fps whatever Max Framerate says** (javap both versions): `FramerateLimitTracker.
  getFramerateLimit()` returns `OUT_OF_LEVEL_MENU_LIMIT` 60 with no level and a screen or overlay open, and 30 (`SHORT_AFK`)
  after 60 s without input under the default Inactivity FPS Limit AFK. `mixin/MainMenuFramerateMixin` lifts only the first to
  the Max Framerate while the themed scene shows (a setting under 120 is kept, killer560 2026-10-16; light-hq-1016: 59.7 ->
  119.3 fps, 2262 unlimited). A frame-rate test after a long session reads the AFK 30 unless it calls `onInputReceived()`.

## Title screen and painted scenes

- **26.2's title screen has a row of icons the themed layout must name.** `TitleScreen.init` adds `FriendsButton` (key
  `gui.friends.open`), language and accessibility between the column and Options/Quit, and Mod Menu 20's icon style adds
  `SmallModMenuButtonWidget` (18 on 26.1.2 used `UpdateCheckerTexturedButtonWidget`; javap). Unrecognized, they sat on top of
  Swap Accounts. `MainMenuTitleLayout` removes them and every other Mod Menu button, classic row included (Friends via
  `McCompat.isFriendsButton`); testkit 341 checks every visible widget and every pair's overlap, Mod Menu loaded, both styles,
  both versions.
- A painted main menu that must move smoothly at full resolution cannot use `g.blit` tiles (GUI_TEXTURED samples NEAREST,
  so a sub-pixel offset snaps a whole pixel). Amber's Aurora submits one `BlitRenderState` with its own pipeline built on
  `RenderPipelines.GUI_TEXTURED_SNIPPET` (which already declares Sampler0 in 26.1.2 and 26.2, so no `withSampler0`) and a
  `TextureSetup` with the LINEAR clamp sampler; the clock rides in the vertex color (24-bit loop fraction) because a GUI
  element has no uniform of its own (testkit 1695, both versions). Pose-change cost in a `GuiRects` batch is in
  [LESSONS-GUI.md](LESSONS-GUI.md).
- **A vertex-color gradient cannot be dithered, so a faint one bands:** `GuiRects`/`fillGradient` colors are interpolated and
  rounded to the 8-bit framebuffer once per layer, so a 20-level sky gradient was 42-row bands with every column stepping on
  the same row (and R, G, B on different rows: colored stripes). `mainmenu/SceneShaders` composites a scene in float in its
  own fragment shader and adds blue noise once. Judge banding by how many columns step TOGETHER between two rows (1.00
  banded, 0.33 dithered), not by run length: correct +-0.5 LSB dither still holds a level for ~20 rows near an exact level.
- **Custom GUI shader parameters ride in a texture:** a `GuiElementRenderState` cannot bind a uniform block, so
  `SceneShaders` writes floats bit-exact into an RGBA8 `DynamicTexture` (`setPixelABGR(Float.floatToRawIntBits)`; the shader
  rebuilds them with `uintBitsToFloat(r | g<<8 | b<<16 | a<<24)`) and the VERTEX shader reads them into flat varyings, so
  fragments fetch nothing. `GUI_TEXTURED_SNIPPET` (position, uv, color, Sampler0) and the vanilla `position_tex_color` shader
  are byte-identical in 26.1.2 and 26.2. A PNG's `.png.mcmeta` `"blur": true` gives a GUI blit linear filtering on both
  (`ReloadableTexture` reads `TextureContents.blur()`).
- **A scene-shader particle carries everything but its color in its UVs:** a `SceneShaders.Quads` quad has only position, uv
  and one color, so `SimpleScenes` puts the parameter slot in u (`slot * 16 + local`) and the particle kind in v
  (`kind * 16 + local`), split in the vertex shader with `floor((uv + 8) / 16)`. That holds only while the local coordinate
  stays inside +-8, so a quad's reach is capped at 7.5 core radii (a firefly's wide glow is cut there, under 1% alpha). The
  backdrop's flat varyings stay at 52 components, under GL 3.3's guaranteed 60.
- **A scene clip can stutter when the scene does not:** x264 at default settings puts a keyframe every 250 frames (a quality
  pop every ~2 s at 120 fps) and holds a slow scene still for several frames, then jumps (Amber Aurora: raw per-frame change
  0.0068-0.0084, the CRF clip 0.0004-0.5). Judge smoothness on the PNG frames, and encode with
  `-g <frames> -x264-params scenecut=0`, at CRF 8 for a slow scene.
- A lossy WebP with alpha written by libwebp at `method=6` (Pillow) made TwelveMonkeys 3.12.0, the mod's decoder, throw
  "Coordinate out of bounds!" in `VP8LDecoder.decodeBwRef` (the lossless ALPH stream) for the full-size Amber picture,
  and the themed main menu switched itself off for the session; Pillow read the file fine (themedl-1104). method 5 (or
  alpha_quality 99) decodes; `tools/theme-assets.py` uses method 5. Check a new picture with TwelveMonkeys itself, not
  Pillow (testkit 1104-logic-themedl-offline draws Amber's in-jar picture).
- Theme assets (themedl-1104): the full pictures and theme loops are GitHub release assets, not jar resources. A picture
  the session already shows FULL is never requested again even after its cached file is deleted (WebpPictures keeps the
  texture), so a test that needs a download must use a picture not yet upgraded, or a loop (always requested while
  Theme Music is on).

## Sound

- **Every vanilla button click is `minecraft:ui.button.click` through `SoundManager.play`**, so the Click Sound option is one
  `@ModifyVariable` on that method (`clicksound/mixin`), not a change per widget. An imported .ogg is not in any resource
  pack: `SoundBufferLibrary.getCompleteBuffer` is answered from the folder by a second mixin, and the decoded `SoundBuffer` is
  kept per file because each owns an OpenAL buffer freed only when the engine clears its library. An `Identifier` cannot hold
  capitals or spaces, so an imported file is named to the engine by a hashed key (`imported/s<hash>`).
- **Profile Viewer pvtweak-1110:** class levels use `LevelTables.catacombsLevel(xp, true)` (overflow, 200M XP per level past 50); only Class Average caps at 50. `layoutTabs()` must run after `panelW` is set in `init()`: before 2026-11-11 it read the previous width (0 on first open) and squeezed every Default tab (testkit 693 failed "a tab runs outside the panel: x 4"). The Recent sidebar highlights the viewed uuid with `selBand`; own account sits above a separator. Testkit 1110-menu-pvtweak.
- **Profile Viewer item looks (pv-item-textures-1128):** problem: InfiniBoom TNT drew as a sheet of paper (killer560, 2026-11-28). Hypixel's API item NBT (inventory blobs and AH `item_bytes`) now carries the look as `components."minecraft:item_model"` beside the 1.8 id, and that id is often paper (InfiniBoom TNT = id 339 + `minecraft:tnt`; 88 catalog items are PAPER with a vanilla model, 834 PAPER with a Hypixel model); `tag.ItemModel`, which `LegacyItems` read, is no longer sent. Fix: `LegacyItems.applyModel` reads the component (a vanilla model becomes that item, a Hypixel one the `ItemLooks` pre-pack look), and `SkyblockItemStackFactory` builds the item a vanilla `item_model` names. Second gap: vanilla's `ItemIdFix` numeric table ends with 1.7, so the ids 1.8 added (165-169, 179-192, 409-431: prismarine, sea lantern, slime block, rabbit, mutton, armor stand, banner, horse armor, name tag, fences, doors) decoded to a barrier, and the flattening table alone left melon blocks as barriers, melon slices as melon blocks and every spawn egg a pig egg. Fix: `LegacyItems` answers from `skyblock/legacy_items.properties`, written by running every 1.8 id, name and damage value through vanilla's whole DataFixer chain (data version 99 to current); never write such a table by hand, and never call the fixer in the game (docs/LESSONS-PERF.md). A row whose modern name a new Minecraft version renames fails testkit 1223-logic-item-names-no-fixer. When a Hypixel item looks wrong, decode a real one first: the auctions feed is public and keyless. Testkit 1128-logic-pv-item-looks (50 slots, the 107 vanilla-model catalog items, all 385 ids of 1.8.9 at damage 0-15; only 49 block-only ids may stay a barrier). Still open: `SkyblockItemStackFactory.resolveMaterialItem` ignores `durability` (every INK_SACK item is black dye in the Item Browser).
- **A settings grid (one row per item, columns of cyclers) is built from compact `SettingsButtonWidget`s** (leaprow-1110,
  Fast/Auto Leap target pages): `.compact()` draws only the value pill across the widget (no label, no row band) while the
  label stays in the message for tooltips, search and tests, and `.dim(on)` greys a kept-but-unused value that stays
  clickable. Name each cell "<Row> <Column>: value" so the tooltip key and search hit are per cell, put the row name in a
  StringWidget sized to its text, return `keepsRows()` true (stackRows would split the row below 380 px), and compute the
  columns once from the content width (`FastLeapSection.grid`). Testkit 1110-ui-leaprow checks the grid at 3 sizes.
- **What's New screen (whatsnew-1111):** `whatsnew/WhatsNewScreen` is hand-drawn from `ScreenChrome` (frame, header, well, row, card, scrollbar) so it follows the menu theme, with the cards under `enableScissor` and its own wheel scroll; its only widget is Back. The data is `assets/killer560smod/whatsnew.json` read once by `WhatsNewData.get()` on a background thread (the screen shows "Loading..." until it lands, never reads in init). A `cheat` item is dropped in a legit build at load. The title-screen button is a `WhatsNewButton` in `MainMenuTitleLayout` (a plain Button.Plain like Mods, in the column under Mods), and Home's Mod section has a What's New row for the custom-title-off case. A ship adds its lines with `tools/whatsnew-add.py`, which leaves test-only lines out. A day's heading (`summary`) is picked again on every ship by `whatsnew_removed20.heading`: the start of one of the day's lines, 5 words to 80 characters, that ends at a whole phrase; "" when no line has one, and the screen then shows the number of changes. One written by hand stays as long as no line starts with it. Never store a cut text (wn-heading-cut-1222: 36 of 46 days were cut at 60 characters, 19 inside a word): the screen wraps the heading and its strip grows. Testkit 1111-ui-whatsnew, 1222-ui-whatsnew-heading.
- **Vanilla title screen entry points (vanillamenu-1116, killer560 2026-11-16: with the themed menu off "there is no real way to access some of our stuff"):** `MainMenuTitleLayout.applyVanilla` (the same AFTER_INIT listener, only when `MainMenuTheme.active()` is false) adds plain `Button.builder` buttons, never the themed `Button.Plain` marker classes, under the vanilla column and shifts Options/Quit down; vanilla 26.3 leaves only ~32 px under the column at 854x480 gui 2, so `sideRows` puts them 98 wide on either side of the column rows instead. `Dungeon Sim` opens whichever sim page was last used (SimMapEditorScreen after the designer). Testkit 1116-ui-vanilla-menu must be listed in `UiSuite.TITLE_CASES` or it runs nothing.
- Dungeon Sim Help (simhelp-1117): `/help` in the sim opens `roomsim/SimHelpScreen` from the data in `SimHelp.pages()` (gated `canAct`, so the command does not exist outside the sim). Testing a mod screen at several sizes: the harness window resize never changes a Screen's own size, `Screen.init(II)` runs `init()` only once, and Auto Scale (AutoScaleScreenMixin) lays a mod screen out on a canvas F times the size you pass, so a test calls `screen.resize(w, h)` (it rebuilds), reads `screen.width` to find F, calls it again with `w/F`, and measures from the layout (the screen keeps its text and panel extents from `layout()`, not from the last frame). 26.3's KeyboardHandler closes a screen on Esc itself (`Screen.keyPressed` returns false for it): test `shouldCloseOnEsc()` then `onClose()`. Testkit 1117-sim-help (also fails on a sim command with no guide row).
- Inventory Sorter saved items drew wrong when not held (invsorttex-1117): a layout kept only the vanilla item id (paper for a Spirit Sceptre), so the red placeholder lost the SkyBlock look. Layouts now also save a "looks" blob per slot (item, skull profile, item_model, custom model data, dye, glint via StorageSearchNbtCodec, `invsort/InvSortLooks`), and an older file resolves from the item catalog (SkyblockItemStackFactory) or Pack Disabler's table; the red tint is unchanged. Testkit 1117-invsort-look-*.
- Profile Viewer HOTM tree (hotmtree-1118): `profileviewer/screen/HotmTree` holds the one perk table. A perk's `slot` is the /hotm menu's inventory slot of a 9-wide menu (column = (slot - 1) % 9, 0 to 6; row = (slot - 1) / 9; tier = 10 - row), so Mining Speed 85 is tier 1 centered and Peak of the Mountain 49 is tier 5 centered. API node ids are the table ids (`special_0` is Peak); the selected ability id comes from `skill_tree.selected_ability.mining`. Foraging (Heart of the Forest) still lists its perks: no slot data for it yet. Testkit 1118-menu-hotmtree puts the cursor on nodes by the same arithmetic as `ExtraPages.drawHotm`; change one, change both.

- Moonglade Beacon menus (foragebeacon-solver-1122, recorded 2026-11-23 with the logger mod): the beacon is NOT a static dial menu. "Moonglade Beacon 0" (main, slots 30 Tune Frequency, 32 Upgrade Signal Strength) opens "Tune Frequency" or "Upgrade Signal Strength", a real-time beat match: row 10-16 is the beacon's beat (a colored pane stepping right, one slot every 15 + 10 * (5 - speed) ticks, a note_block.bass sound at its pitch: 0.095 / 0.794 / 1.492 = Low / Normal / High), row 28-34 yours, buttons Color (13-color cycle, left forward), Speed (1-5, left +1, 5 wraps to 1), Pitch, Pause under it (one beat at 46-52; the upgrade has two, 37-43 and 46-52). Only the sound reveals the target pitch, so `BeaconTuner.onSoundPacket` rides the DungeonAlerts sound hook. The upgrade menu's buttons carry the same "Current speed: N" / "Current pitch: X" lore as the tune's (recorded 6:53 PM with logger beaconmenu-1123); wraps recorded: Color red to white, Speed 5 to 1, Pitch High to Low. Fixtures beacon-tune-1123, beacon-tune2-1123, beacon-upgrade2-1123. Fixtures: testkit resources testkit-ui/beacon-tune-1123.tsv and beacon-upgrade-1123.tsv, replayed by 1122-menu-beacon-tuner and 1123-menu-beacon-upgrade.
- Reclaim Inventory (reclaiminv-all-1123): ReclaimRules decides Boosters from the custom-data boosters list alone, for ANY item type (killer560 11-23: "every possible item you can reclaim"); never add an item-type list. Armor was the only proven capture (11-22).

- Item Protect and the anvil (itemprotect-anvil-1123, owner 11-23: a protected axe could not be put in to be upgraded): Hypixel's Anvil keeps the Item to Upgrade in slot 29 and the Item to Sacrifice in slot 33; only 33 is consumed, so only a click into 33 (carried or hotbar-swapped stack) or a shift-click that lands there (29 already filled, upgrade first) is blocked. Picking a protected item up and taking one out of the anvil are allowed. Rule in `ItemProtect.anvilDecision`; testkit 1123-menu-itemprotect-anvil-upgrade.
- Auto Tune (beacon-autosolver-1123, cheat build): the click logic never counts clicks, it re-reads the panes and buttons every tick. A tune completes only with color, speed, pitch AND slot matching (owner, 11-23), so it keeps Pitch ONE left click short until the panes are in line and ends with that click while both panes have 5+ ticks left in the slot: the menu cannot complete early, and the click that completes is the last. Vanilla predicts a click on a menu button (the item leaves the slot until the server answers), so an unreadable button means wait. Testkit: 1123-menu-autotune-* and 1123-same-autotune-* (own container click, hotbar swap and menu close in the same client tick), fake menu `menu.beacon`.
- Moonglade Beacon, second look (beacontune-issues-nohud-1124, his upgrade at 12:39 PM 11-24, logger session 20261124-123431-54376): (1) the upgrade's two beacon beats were BOTH brown, and his two beats ended both brown; keying beats by color (the first tuner did) saw one beat jumping between two panes. Beats are now followed by their panes (`BeaconTuner.track`: a pane steps when its slot turns gray and the next is colored; when two share a slot, the more-due, never a paused one, is the one that left). (2) Pause FREEZES a beat's step timer and unpause RESUMES it: five unpauses, each next step came the rest of the period later (tune: paused 41 ticks into a 55 period, stepped 14 after the unpause). The 11-23 "one period after unpause" reading had a Speed click during the pause. So Auto Tune pauses right after its own pane steps and unpauses as the beacon's steps onto it. (3) Completion is judged on a click: matched while paused at 6600, completed only on his unpause click at 6605 (each of his beats on its matching beacon beat's slot). A pane's two slot updates can come a tick apart (gray first), so the tracker waits that out instead of losing the pane. Every beat starts its step timer as the menu opens (first step one period after opening in all four recordings), so the first step already measures the speed. Click Delay counts client ticks, not the world time: the time packet can move the world clock 1-2 ticks ahead after a lag, and Auto Tune clicked 3 ticks apart under a delay of 4 on a loaded test client. Fixtures beacon-tune3-1124.tsv, beacon-upgrade3-1124.tsv; testkit 1124-menu-beacon-samecolor, 1124-menu-autotune-samecolor. The owner wants no text HUD for the tuning (11-24): only button outlines.
- Auto Tune slower than by hand (autotuner-slow-1124, his 11-24 11:16 PM runs, 607 and 458 ticks vs his 324-tick hand tune; logger session of that night): (1) a paused pane's last-step time went stale, so after a long pause the tracker read it as overdue and, when your two panes split from one slot, moved the wrong one: the panes swapped, the wrong own sound was subtracted and the beacon's pitch flipped Normal/Low/High (Pitch re-turned five times). `BeaconTuner.step` now moves a paused pane's last-step time on each tick (the timer is frozen). (2) Two beacon beats at one speed step in the SAME tick forever, so neither pitch is heard alone: it sat 200 ticks unclicked. The two pitches heard together are a pair (`JOINT`), the reads only pick whose is which, a tie is a guess that is flipped when the menu does not complete. A beacon pitch is the most frequent clean read (votes), never the last one. (3) Lining up: a pane's step comes when its count reaches the CURRENT Speed's period (run 1: Speed clicks moved the next step to the new period after the last step), Pause freezes the count, so a pane ahead of its beacon pane by d ticks of travel needs a pause of exactly d ticks, started at any moment; waiting for its own step first and for a step after the unpause cost up to two periods each time. The "one Pitch click short" ending is gone: completion is checked on every click, so the click that makes everything match completes it. Testkit 1124-menu-autotune-run1/-run2 (budget 324 ticks), 1124-menu-beacon-autoruns (replay).
- Auto Tune in Upgrade Signal Strength (autotune-signal-1126, his 11 upgrades of 11-26 2:36 AM, logger session 20261125-232944-36672 seg-0008, analyzer killer560s-mod-logs/autotune-signal-1126-an.py): every completion came on an UNPAUSE whose pane only shared its beacon pane's slot (up to 140 ticks out of step), the other beat in step; so only one beat is lined up in step and the other (BeaconAutoTuner.finisher) is paused and unpaused on the slot. Three bugs made 6-28 s upgrades: (1) beat 0 was handled first and its clicks took every Click Delay gap while beat 1's lining-up unpause came due, so beat 1 waited a full lap (19 s at speed 1): a due lining-up unpause now holds every other click; (2) landing() wraps at half a lap, so a pane 1.6-3.5 slots ahead that boostQuicker sent to Speed 5 read "ahead by a pausable amount" and came straight back, ten times (1<->5 on slot 39): the boost ends only once boostQuicker says the pause left is quicker; (3) right after a lining-up unpause the in-step read (beacon steps arrive with 1-2 ticks of jitter) said 2 behind and boosted again: a lined-up beat is judged again only after its pane has stepped since. Rapid Speed toggling does not follow the "count keeps, period changes" model cleanly (win 98: no step at Speed 5 with a 35-tick count), another reason never to flip Speed back and forth.
- Auto Tune click timing (autotune-signal-1126c, his 11-26 recording seg-0008 via killer560s-mod-logs/ats1126c-latency2.py, testkit traces ats1126c-traces/): on Hypixel a click's effect is seen WITH its answer (a Speed click that made a pane overdue stepped it in the very packet that answered it, 6 of 6, never before), and HxBeacon renders the answer with the effect too. So a Pause and its unpause are late by the same ticks and the landing is set by the gap between their SEND ticks alone: count both from the sending and unpause at 0 ticks ahead. A lead learned from each landing (d670a34a0) only chased load jitter. Under load the testkit's server and client ticks drift 1-2 apart, so a line-up can land 2 ticks out while every step reads 0-1 apart (G run 11-26: 421 ticks): a lined-up pane seen within 2 is left alone, and a failed finish with the other beat looking in step hands the finish to that beat (case 1126-menu-autotune-unseen, HxBeacon seenLag). 1124 run1 is bimodal (125 or ~300 ticks) on a 1-tick difference in when its first Speed click lands; both are inside its 324 budget.
- Auto Tune pane identity and phase (beacon-align-1125 round 4): (1) the click's own pickup empties the clicked slot until the server answers, so an empty Pause button read as UNPAUSED and the freeze ended a round trip early (steps 1-2 ticks off): an empty button keeps its last read state. (2) Two of your panes with one color cannot be told apart from the bottom row; tracking let both follow one beacon pane (T7 gave up): while they have never differed in color (`BeaconTuner.known`), Color clicks go first, and once known a slot swap is repaired by color. (3) A Speed click keeps the step count and changes the period, so a pane level with the beacon's at Speed 5 lands a period behind after the clicks down; `BeaconTuneSolver.landing` simulates both timers tick by tick instead of a slot-rate estimate (run1 499 -> ~140 sim ticks). (4) The server closes the menu on whatever click completes, a Speed click too: "done" = the menu closed within a round trip of the last click. Off-repo tick sim of HxBeacon + delayed network: C:\kmtest\sim\beacon (sim.sh) reproduces a case in a second, far faster than a testkit run.
- Leap Order resets (leaporder-reset-1123, killer560 11-23: "my leap menu keeps changing for the custom leap order, it keeps resetting their classes"): his log showed a manual apply of the profile "Semi Legit" at 16:48:15, mid-run. `killer560smod-leapmenu.json` is a profile setting file, so the apply put back the profile's old copy: the old run party, classes, picks and pins. The next mid-run/run-start check then read the party as changed ("class changed", reset notice, "Tank not found" for Fast Leap). The file holds teammate data (picks, pins, run memory), so it is shared content now (`ProfileData.SHARED_NAMES` "leapmenu.json"): no profile saves or replaces it. The Default Order setting in it is shared with it. Testkit 1123-ui-leaporder-profile-kept.
- Leap Order page Class buttons are `gui/DropdownWidget` lists (Auto, then each class; leaporder-reset-1123, killer560 11-23): the screen forwards `clickOpen`/`keyOpen`/`scrollOpen`/`extractOpen` as LfgScreen does, and its tick rebuild waits while a list is open. Right-click on a spot still steps the class. Testkit 1123-ui-leaporder-class-dropdown.
- Leap Order class overrides are his until HE changes them (leapoverride-keep-1123, killer560 11-23: "keep it to my selection"): `LeapRunMemory` skips a player with an override in the tab-list class-change test (run start and mid-run), so a tab-list change neither clears the override and pins nor shows the reset notice; Auto players still follow the tab list, Reset Classes still clears. Testkit 1123-menu-leaporder-override-kept.
- A swap's newcomer pick (the leaver's class, given by the mod) is recorded in `LeapMenuConfig.swapPicks` (`setSwapPick`) and is NOT his selection: the tab-list class-change test still clears it (testkit 1102-menu-leaporder-stalepick); a pick he sets by hand removes the mark. In the same test session 1102-menu-leaporder-ownpick and 2341-menu-leap-memory-hub-same-party fail the same way on the origin jar (picks gone after earlier cases, 11-23): pre-existing, not from this branch.

- Testkit `1102-ui-search-readme` reads README.md from the testkit `modSource` (default: the main checkout beside it), NOT from the jar under test. On 2026-11-24 that checkout was a local 26.3 321 commits behind origin and still listed the shelved Carnival names, so the case "failed" eight names on a jar that passed (readme-search-carnival-1124). Before judging it, set `TESTKIT_MOD_SOURCE` to the worktree that built the jar.

## Card and search-row switch states are cached (search-toggle-wrong-1125)

killer560 2026-11-25: a search result row showed Auto Routes OFF while it was ON. `FeatureCards.state` caches each tab's switch (read once from a freshly built tab) and the tab list is static, so a setting changed by a keybind, a command or a profile since the last read stayed wrong across menu opens; a press on the row then flipped the live setting the other way. `FeatureCards.invalidate()` bumps an epoch (ModScreen.init, every search); a card or row re-reads its own tab once per epoch when drawn, so nothing rebuilds per frame. Any new place that shows a card's on/off reads `FeatureCards.state` (while drawing `drawnState`, below), never its own copy. Testkit 1125-ui-search-switch-fresh changes a setting behind the menu and compares every row of seven queries with the card's own read.
- Auto Sell and Bazaar screens (autosell-bazaar-1125): the Bazaar sell flow titles "At what price are you selling?" and "Confirm Sell Offer" match the default title pattern (sell|trade), and a click on an inventory item in the Bazaar opens its product page, so Auto Sell threw him off the price screen three times. `AutoSellFeature.BAZAAR_FLOW` now refuses Bazaar titles (Bazaar, "A ➜ B", price/confirm/order screens) before the pattern or the NPC hopper is asked. A new Bazaar screen title with "sell"/"trade" goes in that regex. Testkit 1125-menu-autosell-bazaar-never.
- A new mod Screen class or client command root needs a row in the testkit lists the same day: `allow-screens.json` (screens or deny) and `deny-commands.json` (execute or parseOnly). Without it 305-ui-smoke-screens and 306-ui-smoke-commands fail on every build and the lane drops the branch (screenshot-edit-1127: ScreenshotEditorScreen, k560screenshot).

## Own-window screens: gui/WindowScreen

Every window of the mod's own (a list, a form, a page opened by a card or a command) extends `gui/WindowScreen`, never `Screen` with
its own frame, header and buttons. The class owns the panel's size, the 22 high header with Back at its LEFT end (`back()` may go to a
previous page first), the title and the count or hint at the header's right, the 8 padding, 4 gaps, 18 high controls, labels 10 above
their box, the status line in the footer, the list well with rows and scrollbar (`RowList`), a scrolled page (`Page`) and a scrolled
column of controls (`Column`). A screen only says what stands where in `build()` and draws its own content in `draw()`.
- No button that only closes a window: Done, Close, OK and Cancel are the header's Back. A button that saves or applies stays, as the
  `primary` one at the right end of its row; one that deletes is `danger`.
- `init()` keeps what is typed across a rebuild before it calls `build()`: to fill a box put the text in `typed` just before `box()`, or
  call `setValue` on the returned box.
- A form of labeled rows (a node editor, a color picker) extends `gui/FormWindow`: `list()` names the rows, `gone()` says why there is
  nothing to edit any more, and its rows shrink before the last ones drop on a small window. A color square is a `gui/SwatchButton`.
- A short message goes through `say`, `flash` or `complain`, never a screen's own timer. List and page scrollbars are 8 wide and cover
  the row's last 10 pixels; text in a `Page` wraps to the well's width less `PAGE_PAD`.
- A screen with its own design (a map, a wheel, a full-screen editor, a Hypixel reskin) still takes `ScreenChrome.header` and
  `SettingsButtonWidget.back` when it has a header.
- The testkit's `1223-ui-screens-onelook` opens every `WindowScreen` it can build (allow-screens.json, or `specials()` in
  ScreenGallery1223Cases for one that needs data) at three window sizes and fails on a different header or Back spot, on a control
  outside the padding or over another, and on text outside the panel, under a control's edge or over other text.
## The menu search reads the tabs in steps (menusearch-freeze-1223)

killer560's logs of 2026-12-22: the first letter of a search froze the game for 0.4 to 0.8 s in every session, because the key press built all ~250 tabs, most of them three times (rows, card text, switch).
- `MenuSearch.step(leaves, budget)` lists every card by name and description at once and reads the tabs' rows a few ms a frame from `ModScreen.stepSearch()`; each tab is built once. A key press only marks the search as due, never builds a tab there. `ModScreen.searchResults()` finishes the reading in one go: only for Enter or an arrow key with nothing drawn yet, and for tests.
- What a frame draws reads a switch through `FeatureCards.drawnState`, which re-reads stale switches for about 3 ms a frame and shows the last known state until then. Everything else reads `state`.
- The search and the card switches build tabs nobody looks at, so a side effect in `buildWidgets` (network, helper process, "tab opened") goes behind `isOnScreenBuild()`: the Spotify tab used to start its helper on every search. Testkit 1223-ui-search-no-freeze.
