---
paths:
  - "src/main/java/com/killer560/hub/gui/**"
  - "src/main/java/com/killer560/hub/hud/**"
  - "src/main/java/com/killer560/hub/mainmenu/**"
  - "src/main/java/com/killer560/hub/menuthemes/**"
  - "src/main/java/com/killer560/hub/darkmode/**"
  - "src/main/java/com/killer560/hub/livemap/**"
  - "src/main/java/com/killer560/hub/intro/**"
  - "src/main/java/com/killer560/hub/cape/**"
  - "src/main/java/com/killer560/hub/window/**"
  - "src/main/java/com/killer560/hub/windowlayout/**"
---

# Code lessons: gui (split from code-lessons.md, 2026-11-30)

- Nickhider renames by WORD wherever text is drawn (`NameReplacer`), so any name added to its seen set is replaced in
  every string on screen. `namechanger/ChatNames` (2026-11-01) feeds it names from chat (friend/guild joins, party/guild
  chat, PMs, notices); each of its patterns is a whole anchored Hypixel line with a `[A-Za-z0-9_]{3,16}` group, because a
  loose one would turn an ordinary word ("Party", "Maxor") into a fake name everywhere. Testkit 1101-ds-nickhider.
- A new movable HUD element draws in game only if its id is in `HudInGameRenderer.UNDRAWN_ELEMENT_IDS`; registering it only
  lists it in the HUD editor (missed for Advanced Position, Blink and the mining HUDs; docs/LESSONS-HUD.md).
- A spelling sweep can merge map keys: six British/American tooltip key pairs ("color", "border color", ...) became one key
  each and the later entry silently replaced the earlier (a92e0357). After renaming text, check keyed maps for duplicates.
  A branch can do it too: aafast-1027 added a new "arrow align/aura clicks per tick" tooltip (1-7) above the old one (1-4),
  and the old one, later in `SettingTooltipsData`, won (2026-10-27). After a merge: `grep -o 'd\.put("[^"]*"' | sort | uniq -d`.
- Menu tabs share `BaseTab.onOff`/`onOffButton` (cleanup-gui, 2026-10-25): a tab with its own `private static onOff` no longer
  compiles ("cannot override ... in BaseTab"); three tabs written on main beside the cleanup broke the merge that way. Use BaseTab's.
  The cleanup also dropped imports a tab no longer needed (`SettingsButtonWidget` in QuizSolverTab, `DungeonChestValuer` in
  CroesusTab), so an older branch adding a row there fails with "cannot find symbol" after a clean text merge (batch-1026,
  clickguards-1025). Write such rows with `onOffButton` and compile every variant after the merge.
- The first-launch tour (`intro/`, 2026-11-01) opens over the title screen once per instance (fresh or updated; `seen` in killer560smod-intro.json, saved as it opens); in a client gametest
  run it never opens unless `-Dkiller560.test.intro=show` (docs/TESTING-HOOKS.md), so title-screen cases are not
  interrupted. A GUI picture-in-picture (`g.skin`, entity, item models) ignores the pose: transform its box yourself
  under Auto Scale (docs/LESSONS-GUI.md).
- A cheat setting goes under the legit ones even when the owner asks for a legit block "at the bottom" (testkit 512 checks
  every tab): the Etherwarp tab puts Works For last among legit rows and its cheat rows under it (2026-11-01).
- A SkyBlock menu button that "looks different" after a version move is usually vanilla, not Hypixel: 26.3 redrew only
  `map.png`/`filled_map.png` among item textures (Bazaar Create Sell Offer became a folded map); Hypixel's pack has no menu
  models. Pack Disabler's table refresh (NEU snapshots, coverage report, skin check) is in docs/LESSONS.md, Items (2026-11-03).

- HUD editor Edit Bars panel (hudsnap-1108): the panel lays itself out clear of the bars only at init and on panel clicks, so a bar dropped into the panel's column sat under it and the next press there hit the panel ("with Alt held A still snapped" in 399-ui-hud-editor-snap was really a press swallowed by the panel at f0.5; Alt was never the cause). A drop now sets `panelDirty` and the next tick moves the panel clear.
- Sound Effects (soundfx-1109, killer560 2026-11-09): 22 replaceable game sounds (`SoundEffect` enum, matched by vanilla id path; an earlier enum entry wins, so Mob Death keeps wither/villager deaths), all default OFF. A name+switch and its selector were stacked into two lines by `ModScreen.stackRows` in any drawer under 380 units (pure SettingsButtonWidget lines are stacked); a tab whose rows must stay side by side overrides `BaseTab.keepsRows()` (SoundEffectsTab). Row tooltips are generated in `SettingTooltipsData.register` from `SoundEffect.covers` under the key `sound effects/<label>`. Testkit 1109-ui-soundfx (plays each sample id through SoundManager.play, OFF untouched / ON counted with the preset id) and 1109-ui-soundfx-layout.
- Dark Mode (darkall-1110): ONE fill per frame from a `@WrapOperation` on the `GuiGraphicsExtractor.applyCursor` call at the end of `Gui.extractRenderState` (same call on 26.2 and 26.3; the wrapped instance IS the frame's graphics, so the changed method signature does not matter). The old design (Fabric HUD layers plus a `ScreenEvents.afterExtract` tint on chat and mod screens) darkened the chat screen twice, because a screen draws after the HUD pass and the HUD layers still run under it. A global overlay goes at the end of the frame, never per layer or per screen. Testkit counter: `DarkModeFeature.frameFills`.
### Chat Hider display-time hides
- Chat Hider display-time hides (chattidy-1104): a line a mod feature must READ and the owner wants gone from chat (Breaking Power reminder, [Sacks] lines, "You uncovered a treasure chest!") is hidden in `ChatTidy.shouldHide` (ChatTidyMixin, after ChatObserver dispatched it), never in ObjectHiderFeature's ALLOW_GAME, which would starve the readers. Testkit 1104-chattidy-* (hx session: `-Scenario "100-hx-session:,1104-chattidy"`; a bare case name runs nothing of the session).

### Defaults-off pass
- Defaults-off pass (defoff-1104, killer560 2026-11-04): ~46 first-row switches (Croesus, Blood Rush learn spots, Custom Party Finder, Posmsg, RNG Meter, Team Melody share, Etherwarp Waypoints, Auto SS, mining profit/qol/powder rows, GIF Player, DVD, Object Hider, emotes, click translate, chat keybinds, image preview, Spotify lyrics, Armor HUD, AH/BZ, BZ Order Helper, Hide Potion Effects, Experiments, Legit GFS) start OFF; field initializer and `getBool` default must agree. Sim keybinds merged into SimSettingsTab. Testkit `DefaultsOff1104Cases.allOn` turns them on around the 511/513/412 walks (rows hidden while OFF); 1104-ui-defaults-off checks the no-file defaults. Add a new default-off config to its TABLE.

### Untested pass
- Untested pass (untestbugs-1109, mod km-untestbugs / testkit tk-untestbugs): Chat Tabs draw from a HEAD inject on ChatScreen.extractRenderState (ChatTabsScreenMixin) so vanilla's command suggestions draw over them (an afterExtract draw landed on top); the suggestion box rect is read by reflection (private in 26.x). Dark Mode tints the chat screen and HUD editor through DarkModeFeature.tintScreen (AFTER_INIT listener registered at CLIENT_STARTED so it runs last); it tints every screen the mod skins (chat, HUD editor, any com.killer560.hub screen, the AH and Bazaar reskins); vanilla and other mods' screens stay untinted by design. Auto Leap: each leap has its own Off/Fast/Auto and its own Target Mode on its Universal / Set Class Targets row (FastLeapConfig TargetSettings.mode, an old global targetMode becomes every leap's mode), leaps go by class only (saved names are turned into classes or emptied on load, logged once), and the main page has no leap list. A tooltip key is the label before the colon, so a button whose label changes (Start/Stop Autopilot) needs a key per label. Secret Sound waits only the connection's round trip for a chest (clamp(latency*2+50,150,500) ms); a locked-chest line inside it still silences the sound. Secret Aura and Secret Triggerbot are one card (SecretAuraTab, toggle key via ModuleKeybinds EXTRAS 'SecretTriggerbotTab'); Ghost Block and Dungeon Waypoints cards are gone (config files in RETIRED_NAMES). Auto Dialogue has no NPC filter (old key ignored). Status rows (Auto Croesus Idle, Secret Aura Tracked) are removed; Autopilot/Auto Secret buttons read Start/Stop. No Rotate (NoRotateTab) is the old Leap Takes Target's Look, same FastLeapConfig key. Auto Ult has an Ult When section. Reroll on floors defaults F7 and M7 only.

### Friends List party group
- Friends List party group (friendparty-1110): rows are one list with two sentinel header "friends" (In Party, Friends), skipped by rowAt; the party set is re-read in tick() and regroups on change. `ThemeAccent.light/dim` keep the alpha of the amber you pass, so pass 0xFF-alpha colors (0xFFFFAA00): 0xFFAA00 drew an invisible header. Opening the list syncs quietly unless one ran in the last 4 s (FriendsListSync.lastSyncAtMs, 11-09), so a testkit case that expects no sync sets that field first (SocialCases.seedFriends does; 596 had failed "a sync started" since 11-09).

### Shutdown guard
- Shutdown guard (crashguard-1110): another mod's NON-daemon thread (SecretRoutes' HttpClient.send with no timeout, xyz.yourboykyle.secretroutes) kept the JVM alive after Minecraft closed, so vanilla's ClientShutdownWatchdog wrote "Watchdog (Client shutdown from post-main)" on every close, and our crash reporter posted it. `crashreport/ShutdownGuard` (armed by `ShutdownWatchdogMixin`, HEAD of `startShutdownWatchdog`, "post-main" only) looks 11 s later (the watchdog fires at 15 s), logs one WARN naming each non-daemon thread and its mod id, and exits (halt 1.5 s after `System.exit`); a normal close has none and is never touched. `heldBy` adds the holder to such a report's summary. A stack trace hides lambda frames, so a thread started from a lambda shows "no mod frames" (testkit 1110-logic-crashguard-shutdown uses a named class). The real close-and-exit path is not testable in a gametest (it would end the client).

- Hover text (hovertext-1213): the menu's hover box comes only from ModScreen.hoverTextAt (content rows, the drawer header's switch, star, Reset, close, the cards); a control on one of the mod's own screens gets its text with ScreenTip.tip(widget, text). Testkit 1213-ui-hover-every-control hovers every control both ways; a lookup-only check (1209) missed the header switch, which the testkit re-adds as a row but the menu draws itself.
