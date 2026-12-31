package com.killer560.hub.gui;

import java.util.Map;

/** Setting descriptions for {@link SettingTooltips}. Keys: lower-case label text before any ':' - optionally
 *  prefixed with "top-level tab name/" to scope a generic label to one sidebar tab. Keep each description to
 *  one or two short sentences. Split into several methods to stay under the JVM method size limit. */
final class SettingTooltipsData {

    private SettingTooltipsData() {
    }

    /** The Target and Mode columns of one leap row on the Fast/Auto Leap target pages ("Crystal Target", "P3 S1 Mode"). */
    private static void leapCells(java.util.Map<String, String> d, String name, String spot) {
        String dim = " Dimmed while the leap is Off; the choice is kept. Left click forward, right click back (cheat build only).";
        d.put("fast/auto leap/" + name + " target", "Target column: who " + spot + " goes to. On Universal Targets a class"
                + " (the teammate who has it, Leap Order's class picks included) or None. On Set Class Targets the pick for the"
                + " class chosen at the top, or Universal (the Universal Targets page's pick is used)." + dim);
        d.put("fast/auto leap/" + name + " mode", "Mode column: how " + spot + " picks its target. Per Leap: the Target"
                + " column. Posmsg: whoever announced the spot in party chat, with the Target column as backup (its words go"
                + " in the Keywords box under the row)." + dim);
    }

    /** Rows built from a feature's enum exist only in a jar that holds the feature. */
    private static final boolean LEGACY = com.killer560.hub.modules.Modules.installed("clicksound");

    static void register(Map<String, String> d) {
        if (LEGACY) for (com.killer560.hub.clicksound.SoundEffect e : com.killer560.hub.clicksound.SoundEffect.values()) {
            d.put("sound effects/" + e.label.toLowerCase(java.util.Locale.ROOT), "Plays the sound you pick instead of the game's for "
                    + e.covers + ". Off by default; Default keeps the game's sound. Click the sound to step forward, right-click back.");
            d.put("sound effects/" + e.label.toLowerCase(java.util.Locale.ROOT) + " volume", "How loud the sound you picked is for "
                    + e.covers + ", 0-200% in steps of 5 (100% = the game sound's own volume, 0% plays nothing). Above 100% the sound is layered: the game caps one sound at full volume, so 200% plays two copies together (about twice as loud as 100%, distance fade the same). Does not change Default. Letting go plays it once.");
        }
        d.put("replay intro", "Shows the first-launch tour again: how to open the mod, picking a theme, Auto Update and the menus.");
        // Every module's last row (ModuleKeybinds, killer560 2026-11-01).
        d.put("toggle keybind", "A key that turns this feature on and off in game, as its switch does. None by default. Click, then press a key or mouse button; Escape or Backspace clears it.");
        d.put("secret clicked", "Draws a red box on a chest you clicked that was locked (and, with Box On Every Secret, a short gold box on each secret you collect).");
        d.put("box on every secret", "Also draws a gold box for 7 seconds on each secret you collect. Off: a taken secret shows nothing once taken.");
        d.put("locked chest sound", "Plays an anvil sound when the chest you clicked was locked.");
        d.put("mute chest sounds", "In dungeons, silences chest open and close sounds.");
        d.put("mute lever sounds", "In dungeons, silences lever click sounds.");
        d.put("walk when stuck", "Walks only when no etherwarp gets you there, or to get out of a spot a warp cannot leave. Auto Blaze also walks a short step to its next shot when that is quicker than a warp. ON by default.");
        d.put("sell at run start", "Cheat build: once per dungeon, while Dungeons Autopilot waits in the green room, opens /trades, sells everything on your Auto Sell list and closes the menu before moving.");
        d.put("blood rush splits", "Times the blood rush room by room on its own HUD: each room's time from the door into it to the door out, how long its key took, and a slow door click.");
        d.put("dungeon map mini boss", "Marks on the Dungeon Map and the Interactive Map where the miniboss of a big room will stand, in the room's real rotation, from where it was first seen in a real run. Never ordinary mobs. Goes when the room is cleared or the mini is seen dead.");
        d.put("mini boss map color", "The color of the Dungeon Map Mini Boss marker. Follows the menu theme until you pick one; Default puts it back.");
        d.put("hide secret waypoints", "On the blood rush: hides Secret Waypoints while you stand in a room the rush goes through, until the blood door opens. A room that is cleared with its wither door open shows them again; other rooms and the time after the blood door show as normal.");
        d.put("rush style", "Compact is one row a room; Detailed lists each room's door down, last mob, pickup, opened and room total.");
        d.put("rush to chat", "When the Blood door opens, sends you the rush's room times as one chat line (only you see it).");
        d.put("kick rejoin timer", "Kicked out of SkyBlock into a Hypixel lobby, Hypixel makes you wait 60 seconds to rejoin: a HUD counts it down and a title says when you can.");
        d.put("show on all islands", "Also shows the Creation Cooldown outside dungeons, anywhere on Skyblock.");
        d.put("only in green room", "In a dungeon, shows the Creation Cooldown only while you are in the green Entrance room.");
        d.put("chat when over", "Says in chat when the dungeon creation cooldown is over.");
        d.put("block instance creation", "Holds back /joininstance (and the /f7-style shortcuts) while the creation cooldown runs.");
        d.put("hud popup", "Shows a movable warning on screen for 6 seconds. Move it in the HUD editor.");
        d.put("only my class's terminals", "Dungeon Sim F7 phase 3: everything your Sim Class does not do is already done by teammates when the phase starts, so you only have your own terminals, levers and device. A teammate also Superbooms the gates (Mage section 1, Tank 2, Archer 3); if that is your class, you boom it. Read as phase 3 starts.");
        d.put("sim settings/ee3", "Which class does EE3 in section 2. Tank: the Tank does the top lever and the Healer does terminal 1. Heal: the other way round. Read as phase 3 starts.");
        d.put("i3 already done", "The section 3 arrow device was already done by a teammate, so neither Healer nor Berserk has to do it. Read as phase 3 starts.");
        d.put("i4 already done", "The section 4 target device was already done by a teammate, so Berserk does not have to do it. Read as phase 3 starts.");
        d.put("terror loadout spot", "Dungeon Sim: which of the 12 /loadouts spots holds the Terror set (default 1). Choosing a spot the Thermodynamic set sits in swaps the two. Left click forward, right click back. Saved.");
        d.put("thermodynamic loadout spot", "Dungeon Sim: which of the 12 /loadouts spots holds the Thermodynamic set (default 2). Choosing a spot the Terror set sits in swaps the two. Left click forward, right click back. Saved.");
        d.put("death (i4)", "Dungeon Sim F7 Boss: puts you on the i4 plate with your items. Storm dies 5 seconds later and Goldor comes about 3 seconds after that, as in the whole fight, so you can practice the Goldor stun. Same as /start i4.");
        d.put("spawn withers", "Dungeon Sim F7 Boss: ON spawns the boss withers (Maxor, Storm, Goldor, Necron) as Hypixel does. OFF: no wither in any phase, so the arena stays quiet while you set up routes, waypoints and terminals. The phase names and chat lines still show.");
        d.put("block insta clear doors", "Holds back your click on a shut wither door while the room behind it would be insta cleared (it counts as cleared and its key never drops): until a mob is loaded in that room or someone has stood 15 ticks in front of the door. Never blocks a fairy or blood door or the automations.");
        d.put("requeue same floor", "Sends /joininstance for the floor you are on once the 30 s creation cooldown and Auto Requeue's Requeue Delay have passed. Once a run.");
        d.put("party message", "Sends the text below to party chat. Leave it empty for the default line.");
        d.put("gyro color", "The overlay's color and how see-through it is.");
        d.put("order helper", "In Hypixel's Manage Orders menu, colors each order: green when it is filled or has something to claim, yellow when another player's order is better (outbid or undercut), red when it has expired. The order's tooltip says which, against what price, and how old the Bazaar prices are. Draw only: nothing is clicked.");
        d.put("order helper/highlight outbid", "Yellow slot for a buy order below the best buy order, or a sell offer above the cheapest sell offer, by the mod's Bazaar prices. Prices older than 15 minutes are not used.");
        d.put("order helper/highlight expired", "Red slot for an order that has expired.");
        d.put("order helper/highlight filled", "Green slot for an order that is 100% filled or has items or coins to claim.");
        d.put("outbid color", "The outbid / undercut highlight's color and how strong its fill is.");
        d.put("filled color", "The filled / ready to claim highlight's color and how strong its fill is.");
        d.put("show", "While Chat Is Open draws the channel line above the chat input; Always draws it as its own HUD element you can move and scale in the HUD editor.");
        d.put("rare room alerts", "Shows a title and plays a sound the first time Trinity, Tomioka or Duncan shows up on the dungeon map.");
        d.put("rare drop alerts", "Shows a title and plays a sound when an Ice Spray Wand or a Skeleton Master Chestplate drops.");
        d.put("party message (duplicate class)", "Also sends the duplicate class warning to party chat. Off by default.");
        d.put("wither king statue box", "M7 phase 5: draws a box in each dragon's color around every statue still standing.");
        d.put("dimensional slash alert", "M7 phase 5: shows a title while you stand in a Dimensional Slash zone (around the glowstone the Wither King places).");
        d.put("key spawn alert", "Shows a title and plays a sound when a Wither Key or Blood Key appears.");
        d.put("pre-boss warning", "The moment the Watcher lets you pass (the last blood mob dies), lists what is still missing for S+ (crypts, uncleared rooms, secrets) before you take the portal.");
        d.put("crypt reminder", "Once the run clock passes the set time with fewer than 5 crypts, shows the crypt count. Outside the boss only, once a run.");
        d.put("remind at", "The time after the run starts (the first gate drops) at which the Crypt Reminder checks your crypts: 0:05 to 2:00 in 5 second steps (default 0:45).");
        d.put("warning sound", "Plays a sound with the Score Warning titles.");
        d.put("ice spray alert", "Shows an \"Ice Spray Livid!\" title and a sound the moment Livid's opening invulnerability ends.");
        d.put("hide wrong livids", "Stops drawing every Livid clone and its name tag once the real one is known. Render only: they stay hittable.");
        part1(d);
        part2(d);
        part3(d);
        mining(d);
        SettingTooltipsMining3.register(d);
        SettingTooltipsQol.register(d);
        SettingTooltipsAudit.register(d);
        invSortAndAutoSell(d);
        customPartyFinder(d);
        autoAcceptInvites(d);
        bazaarFlip(d);
        crosshair(d);
        autoSecret(d);
        menuTheme(d);
        clickSounds(d);
        colourPicker(d);
        slotTextAndCompactor(d);
        priceTooltip(d);
        settingsSweep(d);
        blink(d);
        miningQol(d);
    }

    /** The Mining tabs pulled from staging-mining-3 (2026-11-04). */
    private static void mining(Map<String, String> d) {
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            // Mining's cheat block. Inside the constant, so a legit jar carries none of these strings.
        }
    }

    /** The pre-2.0 Mining category (miningqol/, to-do Doc 2026-11-01). */
    private static void miningQol(Map<String, String> d) {
    }

    /** Blink's rows (killer560, 2026-10-26: no explanation lines in the tab, just the settings and short hovers). */
    private static void blink(Map<String, String> d) {
    }

    private static void priceTooltip(Map<String, String> d) {
        // killer560, 2026-10-15: price lines on item tooltips (pricetooltip/, gui/tab/PriceTooltipTab).
    }

    private static void slotTextAndCompactor(Map<String, String> d) {
        d.put("garden plot menu", "While your inventory is open in the Garden, a 5x5 grid of the plots sits beside it with the Barn in the middle. Click a plot to teleport to it with /plottp, the Barn with /plottp barn.");
    }

    private static void colourPicker(Map<String, String> d) {
        // Every color setting's picker (gui/ColorPickerScreen), 2026-10-13: Copy / Paste / Recent between menus.
        d.put("color picker/copy", "Copies this color to the clipboard as #RRGGBB (#AARRGGBB when it is see-through), and adds it to Recent. Ctrl+C does the same.");
        d.put("color picker/hex", "The color as hex. Type #RRGGBB or #AARRGGBB to set it; Enter applies it and closes the picker.");
        d.put("color picker/paste", "Uses the color on the clipboard: #RRGGBB, RRGGBB, #RGB, 0xRRGGBB or #AARRGGBB. Ctrl+V does the same; anything else is refused.");
        d.put("color picker/set default", "Puts this setting's own default color back.");
        d.put("color picker/back", "Closes the picker. The color is already saved as you change it.");
        d.put("color picker/alpha", "How see-through the color is. A pasted color without alpha keeps this value.");
    }

    private static void clickSounds(Map<String, String> d) {
        // killer560, 2026-10-15: the menu click sound and the Descriptions switches (clicksound/, gui/tab/ClickSoundsTab, DescriptionsTab).
        d.put("click sounds", "The sound every button click makes. Default is Minecraft's own click; the presets are short original sounds; Import adds your own .ogg.");
        d.put("click sounds/click sound", "Default (Minecraft's click), a preset (Soft Tap, Tick, Pop, Wood Knock, Chime, Bleep, Water Drop, Coin Clink, Marimba, Deep Thud, Zap or Sparkle) or a sound you imported. Left click goes to the next and plays it, right click back.");
        d.put("click sounds/click volume", "How loud the chosen click is, 100% to 500%. Above 100% the click plays in layers, so 300% is three copies together. It is also scaled by your Minecraft master volume.");
        d.put("click sounds/preview", "Plays the chosen click once.");
        d.put("click sounds/open sound folder", "Opens the folder your imported sounds live in. Drop an .ogg, .wav or .mp3 in (under 1 MB, up to 10 seconds), then step Click Sound to it.");
        d.put("click sounds/import from clipboard", "Copy a sound or video file's path (Shift + right click, Copy as path), then press this. The file is imported and chosen; a video or long sound is cut to 3 seconds by ffmpeg.");
        d.put("sound effects", "Replaces game sounds with the sound you choose: an arrow hitting, every left click that hits a mob or a block, a mob dying, a block breaking. Each row picks its sound; Default keeps the game's own. Off by default.");
        d.put("sound effects/arrow hit", "An arrow hitting a mob or a player: the game's arrow-hit sound is replaced by the sound you choose here.");
        d.put("sound effects/attack hit", "Every left click that hits a mob: Minecraft's attack sound is replaced. Heard from where the mob is, like the original.");
        d.put("sound effects/block hit", "Every left click on a block: the hit sound you hear while mining is replaced. Heard from the block, like the original.");
        d.put("sound effects/mob death", "A mob dying (not a player): its death sound is replaced.");
        d.put("sound effects/block break", "A block breaking: the sound it makes when it is mined is replaced.");
        d.put("sound effects/sound", "The sound this effect plays: Default (the game's own), a preset, or an imported file from the sound folder. Left click steps to the next and plays it, right click goes back.");
        d.put("sound effects/open sound folder", "Opens the folder imported sounds live in. Import a file here, then step a row's Sound to it.");
        d.put("sound effects/import from clipboard", "Copy a sound or video file's path (Shift + right click it, Copy as path), then press this to import it into the sound folder.");
    }

    private static void menuTheme(Map<String, String> d) {
        // Option A menu, 2026-10-12: the menu's color presets and Custom colors (gui/tab/MenuThemeTab).
        d.put("menu theme/menu theme", "Amber, Dark, Light, Ocean, Viridian or Custom. Left click goes to the next, right click back.");
        d.put("theme", "This screen's own colors. Theme Default follows the mod menu's theme; Amber, Dark, Light, Ocean, Viridian or Custom (the menu's Custom colors) apply to this screen only. Left click goes to the next, right click back.");
        d.put("menu theme/animations", "How the mod menu moves: Smooth eases hovers, switches, the drawer, scrolling and opening; Reduced keeps only short color fades (nothing slides or grows); Off changes everything at once. Left click goes to the next, right click back.");
        d.put("menu theme/animation speed", "How fast the mod menu's animations run: Slow, Normal, Fast (the default) or Extra Fast. Drag or click the slider; it stops on each speed.");
        d.put("menu theme/accent", "Custom: the color of titles, selections, outlines and buttons. Changing any color switches the menu to Custom, started from the theme you were on.");
        d.put("menu theme/panel background", "Custom: the menu's background. A light color turns on the light look (gray outlines, soft shadows, dark text expected).");
        d.put("menu theme/card background", "Custom: the feature cards and the boxes on Home.");
        d.put("menu theme/save as new theme", "Keeps the colors the menu is drawn in now as a new saved theme (named Custom 1, Custom 2...) and switches to it.");
        d.put("menu theme/reset custom to", "Sets every Custom color back to the theme named on the button.");
        d.put("menu theme/use", "Draws the menu in this saved theme. While it is in use, changing a Custom color changes this theme too.");
        d.put("menu theme/in use", "The menu is drawn in this saved theme. Changing a Custom color changes this theme too.");
        d.put("menu theme/delete", "Deletes this saved theme. Asks for a second click.");
        d.put("menu theme/confirm", "Click again to delete this saved theme.");
        d.put("menu theme/text", "Custom: the color of names, labels and descriptions.");
        d.put("menu theme/switch on", "Custom: the color of a switch that is on.");
        for (String preset : new String[]{"Amber", "Dark", "Light", "Ocean", GreenTheme.NAME}) {
            d.put("menu theme/reset custom to " + preset.toLowerCase(java.util.Locale.ROOT), "Puts Custom's five colors"
                    + " back to the " + preset + " preset it was started from.");
        }
    }

    private static void autoSecret(Map<String, String> d) {
        d.put("auto trap/auto trap", "Cheat build: runs a built-in path through New Trap and Old Trap. It only completes the trap and does not collect the secrets, and you cannot record your own path. Dungeons Autopilot uses trap rooms only with this on.");
        d.put("auto trap/new trap", "Run New Trap's built-in path. Off: Auto Trap leaves New Trap alone. Completes the trap only, no secrets.");
        d.put("auto trap/old trap", "Run Old Trap's built-in path. Off: Auto Trap leaves Old Trap alone. Completes the trap only, no secrets.");
    }

    private static void part1(Map<String, String> d) {
        d.put("highlight best", "Marks the slot of the best reward on the open RNG Meter page: the most coins per meter point, the same number the ranking shows. Rewards with no price are never picked.");
        d.put("rng meter overlay/highlight color", "The color of the Highlight Best mark on the slot and on the ranking's best row. The default follows the menu theme.");
        d.put("rng meter overlay enabled", "Shows a coins-per-meter-point ranking next to Hypixel's RNG Meter menus.");
        d.put("bazaar pricing", "Chooses whether RNG Meter rewards use Bazaar Instant Buy or Instant Sell prices.");
        d.put("exact", "Type the exact value for the slider beside it, the slider follows when you press Enter or click away.");
        d.put("price refresh interval (minutes)", "How often the Bazaar and Auction House prices are re-fetched, in minutes (1 or more). Lower is fresher but heavier: the AH scan reads every auction page.");
        d.put("refresh now", "Fetches fresh Bazaar and AH lowest-BIN prices right away.");
        d.put("auction house/refresh now", "Scans the Auction House again right away for fresh listings and prices.");
        d.put("terminal solver", "Highlights the correct slots to click in F7/M7 terminals.");
        d.put("highlight scale", "Size of the terminal solver visuals, 50-500%.");
        d.put("custom gui", "Replaces the terminal window with a bigger centered panel showing only the slots you need.");
        d.put("panes", "Highlights the red panes to click in the panes terminal.");
        d.put("rubix", "Shows which panes to click, and how many times, in the same-color terminal.");
        d.put("dungeon/numbers", "Highlights the next pane to click in the Click in Order terminal.");
        d.put("numbers", "Changes how numbers are shown for this feature.");
        d.put("starts with", "Highlights every item starting with the requested letter in the What Starts With terminal.");
        d.put("select", "Highlights every item of the requested color in the Select All terminal.");
        d.put("melody", "Detects the Melody terminal so Custom GUI (and Auto Terminals, cheat build) can handle it.");
        d.put("numbers 3-tier reveal", "Also highlights the 3rd upcoming click in the Numbers terminal, not just the next two.");
        d.put("open termism", "Opens Termism, a practice screen with fake F7 terminals; same as /termism.");
        d.put("show highlights", "Draws boxes on the Simon Says buttons you still need to click.");
        d.put("show numbers", "Writes each button's order number on the Simon Says buttons.");
        // "dungeon/style" (Simon Says' text) is gone (Option A menu, 2026-10-12): Simon Says has its own "simon says/style",
        // and the category key only put Simon Says' text on Etherwarp Waypoints' Style row.
        d.put("style", "How this highlight is drawn: filled, outline only, or both.");
        d.put("dungeon/scale", "Size of the numbers drawn on the Simon Says buttons.");
        d.put("scale", "Size of this feature's on-screen element.");
        d.put("1st color", "Color of the highlight on the button to click next.");
        d.put("2nd color", "Color of the highlight on the button after the next one.");
        d.put("3rd color", "Color of the highlight on every later button in the sequence.");
        d.put("dungeon/prevent misclicks", "Blocks clicks on the wrong Simon Says buttons; hold Shift to click anyway.");
        d.put("prevent misclicks", "Blocks clicks that would be wrong for the current puzzle.");
        d.put("announce progress", "Sends 'SS n/4' in party chat after each Simon Says round ('n/5' on a server still running the old 5-round device, such as p3sim).");
        d.put("party tracker", "Shows each teammate's Simon Says progress and ETA from party chat.");
        d.put("announce key", "Keybind that sends your reset message to party chat.");
        d.put("auto message", "Sends your reset message in party chat whenever the device resets.");
        d.put("reset message", "The party chat text sent when Simon Says resets or restarts, or when you press the Announce Key.");
        d.put("dungeon/trigger bot", "Clicks the next correct Simon Says button once your crosshair is on it (cheat build only).");
        d.put("trigger bot", "Clicks the correct target once your crosshair is on it (cheat build only).");
        d.put("auto solve", "Clicks the whole Simon Says sequence for you each round (cheat build only).");
        d.put("dungeon/trigger bot delay", "How long (0-500 ms) your crosshair must stay on the button before clicking (cheat build only). Clicks go out on the game tick, so it rounds up to whole 50 ms ticks.");
        d.put("trigger bot delay", "How many milliseconds Trigger Bot waits before clicking (cheat build only).");
        d.put("dungeon/mode", "Auto Solve click style: Rotate aims your camera at each button, No Rotate does not (cheat build only).");
        d.put("mode", "Left click cycles how this feature behaves, right click goes back.");
        d.put("pacing", "How Auto Solve times its clicks: fixed delay or a target total time (cheat build only).");
        d.put("dungeon/click delay", "Milliseconds (0-3000) Auto Solve waits between clicks (cheat build only).");
        d.put("click delay", "Minimum time in milliseconds between clicks for this feature.");
        d.put("timer target", "SS time (8-11 s) Auto Solve aims for, from S1 start (or your first start click) to completion; Rotate needs about 10 s or more (cheat build only).");
        d.put("variance", "Random jitter up to 250 ms added to the target time (cheat build only).");
        d.put("auto restart ss", "Clicks the start button again when the device breaks (cheat build only).");
        d.put("restart key", "Keybind that restarts Simon Says by clicking the start button (cheat build only).");
        d.put("auto start", "Clicks the start button for a skip when Goldor's opening line appears (cheat build only).");
        d.put("dungeon/delay", "Gap between Auto Start clicks, 1-20 ticks (cheat build only).");
        d.put("delay", "Wait before this feature acts, in ticks or ms.");
        d.put("full block", "Enlarges the click hitboxes of levers, buttons, chests and Wither Essence (cheat build only).");
        d.put("dungeon/levers", "Enlarges lever click hitboxes so they are easier to hit (cheat build only).");
        d.put("levers", "Includes levers for this feature.");
        d.put("buttons", "Enlarges button click hitboxes so they are easier to hit (cheat build only).");
        d.put("button shape", "Flat covers the face a button is on; Full Box covers the whole block (cheat build only).");
        d.put("dungeon/chests", "Enlarges chest click hitboxes to a full block (cheat build only).");
        d.put("chests", "Includes secret chests for this feature.");
        d.put("dungeon/wither essence", "Enlarges the click hitbox of Wither Essence skulls (cheat build only).");
        d.put("wither essence", "Includes Wither Essence skulls for this feature.");
        d.put("dungeons only", "Only enlarges hitboxes inside Catacombs or Master Mode runs (cheat build only).");
        d.put("boss only (levers/buttons)", "Enlarges levers and buttons only during the F7/M7 boss fight (cheat build only).");
        d.put("auto terminals", "Auto-clicks F7 terminals for you (cheat build only, against Hypixel rules).");
        d.put("auto panes", "Auto-clicks the panes terminal (cheat build only).");
        d.put("auto rubix", "Auto-clicks the same-color terminal (cheat build only).");
        d.put("auto numbers", "Auto-clicks the Click in Order terminal (cheat build only).");
        d.put("auto starts with", "Auto-clicks the What Starts With terminal (cheat build only).");
        d.put("auto select", "Auto-clicks the Select All terminal (cheat build only).");
        d.put("auto melody", "Auto-clicks the Melody terminal when the moving pane lines up (cheat build only).");
        d.put("dungeon/min delay", "Shortest random wait between auto terminal clicks, 80-500 ms (cheat build only).");
        d.put("min delay", "Shortest random wait in milliseconds between automated clicks (cheat build only).");
        d.put("dungeon/max delay", "Longest random wait between auto terminal clicks, 80-500 ms (cheat build only).");
        d.put("max delay", "Longest random wait in milliseconds between automated clicks (cheat build only).");
        d.put("block input while auto-clicking", "Ignores your own clicks and keys in a terminal while it is being auto-clicked (cheat build only).");
        d.put("melody skip mode", "Edges: the Lookahead's extra rows are clicked only when the target is the first or last slot of the row; a target on a middle slot is played one row at a time, whatever the Lookahead. All: every remaining row is clicked after any proper click (cheat build only).");
        d.put("melody lookahead", "Extra rows clicked right after a proper Melody click, 0-2: 0 clicks only that row, 2 clicks all 3. With Skip Mode Edges only when the target is the first or last slot (cheat build only).");
        d.put("experiment solver enabled", "Turns on the Experimentation Table solver for Chronomatron, Ultrasequencer and Superpairs.");
        d.put("auto-solve superpairs", "Lets the bot play Superpairs too (cheat build). Off also hides the Superpairs highlights.");
        d.put("superpairs pairs", "Every Pair matches all revealed pairs; Skip Plain XP saves clicks for other rewards (cheat build).");
        d.put("adaptive timeout", "While the server lags, the bot waits that much longer for a Superpairs click to land (cheat build).");
        d.put("block input in menu", "Ignores your own clicks and keys in container menus while the bot runs (cheat build).");
        d.put("skip metaphysical serums", "Superpairs leaves Metaphysical Serums for the very end, only if clicks remain (cheat build).");
        d.put("t7 drops first", "Superpairs claims a T7 book before anything but the Nadeshiko Dye, and nothing else until it has it (off by default; cheat build).");
        d.put("explore before claiming", "Superpairs leaves rewards worth up to Hold Back Up To until the board is known, then goes back for them; with few clicks left it risks its smallest known XP pair on one more exploring turn when that is likely to pay (off by default; cheat build).");
        d.put("hold back up to", "With Explore Before Claiming: rewards worth this many coins or less wait until the board is known. 0-3,000,000 in 100,000 steps, 1,000,000 by default.");
        d.put("auto-swap to guardian pet", "Before a run, equips your best Guardian pet via /pets (cheat build).");
        d.put("stop at", "When to leave Chronomatron and Ultrasequencer: Max Clicks or Max XP (cheat build).");
        d.put("auto experimentation table/click delay", "Least time between two of the bot's clicks, 150-1000 ms in 50 ms steps, 400 by default (cheat build only).");
        d.put("first click delay", "Wait before the first click of each Chronomatron or Ultrasequencer round, 150-3000 ms, 600 by default (cheat build).");
        d.put("auto terminals/first click delay", "How long Auto Terminals waits after a terminal opens before its first click, 0-300 ms (cheat build only).");
        d.put("random delay (max)", "Cheat build: max random extra delay added to every bot click, 0-1000 ms in 50 ms steps, 50 by default. It only adds time.");
        d.put("auto-renew charges", "Cheat build: how many Renew Experiments charges (0-3) the bot buys per day.");
        d.put("max titanic price", "Cheat build: the most the bot pays for a Titanic Experience Bottle, 1,000,000 by default, 0 disables. Drag in 50k steps or type an exact amount.");
        d.put("click protection", "Blocks clicks on the wrong Chronomatron or Ultrasequencer slot; hold Shift to click anyway.");
        d.put("notify max clicks reached", "Sends a chat message and sound when you hit the max Superpairs click bonus or run out of clicks.");
        d.put("experimentation table profit", "Tracks the rewards you claim from the Experimentation Table: coins, Enchanting XP and Bits spent.");
        d.put("profit tracker/open /profit", "Opens /profit, the profit trackers' screen.");
        d.put("chat translate enabled", "Run /translate to change the language, or pick it below; all your messages are then sent in that language. Your messages are sent to Google Translate (or MyMemory) to be translated.");
        d.put("search", "Type part of a language name to filter the list, then click the language you want.");
        d.put("chat/<- back", "Returns to the feature's main settings.");
        d.put("<- back", "Returns to the main settings page for this feature.");
        // ---- chat-batch (2026-10-08): Chat Hider (was Hide Chat Messages + Chat Tidy), Copy Chat ----
        d.put("chat/volume", "Loudness of the Auto Meow cat sound, 0-200%.");
        d.put("volume", "Loudness of this feature's sound, from silent to full.");
        d.put("chat destination", "Which chat the lyrics are sent to: Party, All, Guild, Co-op / Plain, or Mod Chat.");
        d.put("lyrics mode", "Sends every lyric line, or only announces the song when it changes.");
        d.put("chat censor", "Stars out words in the lyrics you send to chat. All: every swear word. Minimal: slurs only. None: nothing.");
        d.put("share my song", "Shows the song you play on Spotify as a line above your name to the other mod users in your lobby (your party's in a dungeon). Supporters only: grayed out for everyone else, and nothing is ever sent from a non-supporter. Only while Show Me As A Mod User is on. You see your own line above your name in F5. Share What picks the song name, the lyric line you are on, or both; hidden while paused or on an ad. Spotify's private session cannot be seen, so this switch is the only control. Off by default.");
        d.put("show others' songs", "Shows the song another mod user who is a supporter shares, as a line above their name, within 16 blocks, and the lyric line they share with the word they are on lit. Your Display Censor applies; slurs are always hidden. You see every mod user in your lobby, partied or not, and your party too; the hover says what is connected right now. On by default.");
        d.put("audio", "Loops the audio files toggled on below.");
        d.put("speed", "Playback or movement speed, where 1 is normal.");
        d.put("open gif / audio folder", "Opens the folder where you drop .gif and audio files. It is shared by every instance and Minecraft version on this PC.");
        d.put("rescan folder", "Reloads the GIF folder so new or removed files show in the lists.");
        d.put("columns", "How many columns the grid or panel uses.");
        d.put("+ add new dvd", "Adds a new bouncing DVD-screensaver box and opens its setup.");
        d.put("edit", "Opens this DVD box's setup to change its content, look and speed.");
        d.put("profiles/delete", "Permanently deletes this saved profile. Asks for a second click.");
        d.put("profiles/confirm", "Deletes this saved profile now. It cannot be undone.");
        d.put("delete", "Removes this entry.");
        d.put("text", "Makes this box show text; type the words in the text step.");
        d.put("gif", "Makes this box show a GIF; click in the GIF step to cycle through your .gif files.");
        d.put("<- back to list", "Returns to the list of DVD boxes; changes already set are kept.");
        d.put("background", "Draws a backdrop behind this element.");
        d.put("change color on corner hit", "Switches the text to a random color when the box hits a corner exactly.");
        d.put("change color on any wall hit", "Switches the text to a random color every time the box bounces off an edge.");
        d.put("next ->", "Goes to the next DVD setup step.");
        d.put("width", "Width or line thickness of this element.");
        d.put("height", "Height of the GIF box in pixels; type it in the box.");
        d.put("corner sound", "Click to pick what plays when the box hits a corner exactly: a game sound, one of your audio files, or None.");
        d.put("corner volume", "How loud the corner sound is, 0% to 500%. Above 100% it plays in layers, so 300% is three copies together.");
        d.put("on screen corner text", "Text shown on screen when the box hits a corner; {name} becomes the GIF or DVD name.");
        d.put("corner hit message", "Text shown on screen when the box hits a corner; {name} becomes the GIF or DVD name.");
        d.put("done", "Finishes setting up this DVD box and returns to the list.");
        d.put("custom leap menu", "Replaces Hypixel's Spirit Leap menu with 4 big teammate boxes; click one or press 1-4 to leap.");
        d.put("show who is in core", "F7/M7, from P3 section 4 until you are in Core: shows which teammates are already in the Core. Needs a teammate to be loaded near you; one too far away has no known position and counts as not in Core. Turn on the two options below.");
        d.put("only show players in core", "From section 4 until you are in Core, the Custom Leap Menu lists only the teammates already in Core (alive and loaded). Nobody in Core, or none known, shows everyone as normal. Each button stays in its own quarter. Does not change Fast Leap, Auto Leap or AP3 leap targets.");
        d.put("highlight core quadrant", "From section 4 until you are in Core, with no menu open, fills and outlines the screen quarter where each teammate already in Core has their leap button (the Leap Order's quarter).");
        d.put("core color", "Color of the Core highlight: each teammate's class color, one custom fill and outline color, or a fill and outline color for each of the four leap spots.");
        d.put("core fill transparency", "How see-through the Core highlight's fill is. 0% is solid, 100% leaves only the outline.");
        d.put("core fill color", "Fill color of every highlighted quarter in the Core highlight.");
        d.put("core outline color", "Outline color of every highlighted quarter in the Core highlight.");
        d.put("top left fill color", "Fill color of the top left leap spot in the Core highlight.");
        d.put("top left outline color", "Outline color of the top left leap spot in the Core highlight.");
        d.put("top right fill color", "Fill color of the top right leap spot in the Core highlight.");
        d.put("top right outline color", "Outline color of the top right leap spot in the Core highlight.");
        d.put("bottom left fill color", "Fill color of the bottom left leap spot in the Core highlight.");
        d.put("bottom left outline color", "Outline color of the bottom left leap spot in the Core highlight.");
        d.put("bottom right fill color", "Fill color of the bottom right leap spot in the Core highlight.");
        d.put("bottom right outline color", "Outline color of the bottom right leap spot in the Core highlight.");
        d.put("queue leap", "Right-clicking a Spirit Leap or Infinileap opens the leap menu at once; your pick is clicked the moment Hypixel's menu arrives. You can't walk until the leap lands (cheat build only).");
        d.put("show leap order reset", "Shows the \"Leap Order reset\" title and chat line when a party change resets your pins and picks. Off hides both.");
        d.put("use class colors", "Colors each leap menu box by that teammate's class; off draws every box in orange.");
        d.put("show player heads", "Draws each teammate's face (their real skin) at the left of their leap menu box.");
        d.put("show map during clear", "On: during the clear the leap menu is the dungeon map with each teammate's face; boxes again in the boss. Off: the four teammate boxes everywhere. Keys 1-4 work in both.");
        d.put("default order", "Where each teammate goes by class until you move them by hand: Odin, A-Z Class, Z-A Class or Hypixel's own order.");
        d.put("open custom leap order editor", "Opens the Leap Order editor to set which teammate goes in each of the 4 spots.");
        d.put("fast leap", "Left-clicking a Spirit Leap or Infinileap leaps straight to your target (cheat build only).");
        d.put("fast/auto leap/mode", "This leap's Target Mode, how it picks its target: Per Leap (the target on the Targets page in use) or Posmsg (whoever announced the spot in party chat, with that target as backup). Applies to both Targets pages (cheat build only).");
        d.put("block inputs", "Blocks keyboard and mouse input while a fast or auto leap runs.");
        d.put("fast mode", "Holds movement and blocks inputs only while the leap menu is open, not the whole leap.");
        d.put("swap back", "Switches back to the hotbar slot you held before the automatic action.");
        d.put("door opener leap", "Fast leap goes to whoever last opened a Wither or Blood door; in Auto mode, leaps as soon as one opens.");
        d.put("crystal leap", "F7 P1 (crystals): fast leap to this target; in Auto mode, leaps the moment you pick up an Energy Crystal.");
        d.put("predev leap", "F7 during P1/P2: fast leap to the predev target; in Auto mode, leaps on Storm's 'happy to show you' line.");
        d.put("green pad leap", "F7 P2 green pad: fast leap to its target; in Auto mode, leaps on Storm's 1st crush.");
        d.put("yellow pad leap", "F7 P2 yellow pad: fast leap to its target; in Auto mode, leaps on Storm's 2nd crush.");
        d.put("purple pad leap", "F7 P2 purple pad: fast leap to its target; in Auto mode, leaps on Storm's 1st crush.");
        d.put("py healer leap", "F7 P2 healer PY spot: fast leap to its target; in Auto mode, leaps when a teammate reaches it.");
        d.put("storm death leap", "F7 P2 off the pads: fast leap to its target; in Auto mode, leaps when Storm dies.");
        d.put("p3 leap", "F7 P3: fast leap to the target for the section you stand in (I3 Leap while in section 3 before section 1 is done); in Auto mode, leaps when a section completes.");
        d.put("middle leap", "F7 P4 outside the middle: fast leap to its target; in Auto mode, leaps on Necron's 'impressive trick' line.");
        d.put("p4 leap", "F7 P4 in the middle: fast leap to its target; in Auto mode, leaps on Necron's 2nd 'ARGH!'.");
        d.put("relic leap", "F7/M7 P5: fast leap to its target; in Auto mode, leaps as soon as you pick up a relic.");
        d.put("auto", "Leaps automatically when this leap's trigger happens.");
        d.put("after blood off", "Stops Door Opener leaps once the Blood door is open.");
        d.put("gate blown only", "P3 Auto leaps wait until the section is finished and its gate is blown.");
        d.put("name", "Type the player or display name this row uses.");
        d.put("class", "Picks a dungeon class for this setting. Left click cycles forward, right click back.");
        d.put("keywords", "Posmsg mode: comma-separated words; when a party member says one in chat, they become this target.");
        d.put("backup name", "Posmsg mode: IGN to leap to when nobody has announced this spot yet.");
        d.put("backup", "Posmsg mode: leaps to the first alive teammate of this class if nobody called the spot.");
        d.put("leap message enabled", "Sends the messages below to party chat after you leap to someone.");
        d.put("cringe message", "Sends a random cringe line to party chat after each Spirit Leap.");
        d.put("\"leaping to\" message", "Sends your own Leaping To line to party chat after each Spirit Leap.");
        d.put("leaping to message", "The party message sent after a leap; {name} becomes the player you leapt to.");
        d.put("i4 leap", "Leaps you out from the i4 spot to your chosen target (cheat build only).");
        d.put("prevent inputs", "Holds movement and blocks clicks, scroll and camera while Auto i4 runs.");
        d.put("backup class", "Melody backup class: leaps to the first alive teammate of that class.");
        d.put("backup player", "Type the IGN used as the Melody backup.");
        d.put("+ add custom waypoint", "Adds a custom waypoint; type its message, then stand on the spot and press Set To My Position.");
        d.put("enabled", "Turns this entry on or off.");
        d.put("message", "What is typed into party chat when you walk in, like at hee2.");
        d.put("set to my position", "Saves where you are standing as this waypoint's center.");
        d.put("show radius", "Draws the ring in the world; off still sends the message when you walk in.");
        d.put("radius", "Distance in blocks this waypoint or route point covers.");
        d.put("send mel coords on open", "Sends your block position to party chat when a Melody terminal opens (F7/M7 boss).");
        d.put("salvage helper", "Marks cheap dungeon gear in the Salvage Items and Trades menus so you can see what is safe to salvage or sell. Highlight only: it never clicks. Needs item prices, which it loads in the background.");
        d.put("salvage helper/highlight in salvage menu", "Marks dungeon gear worth less than the Max Item Value (its lowest BIN) in the Salvage Items menu and your inventory beside it, pulsing in your menu theme's color.");
        d.put("salvage helper/highlight in trades menu", "Marks dungeon gear worth less than the Max Item Value in the Trades menu, pulsing in your menu theme's color, so you know what to sell.");
        d.put("salvage helper/max item value", "Gear whose lowest BIN is at or above this is never marked; gear with no known price is never marked either. Click to step up, right click to step back.");
        d.put("expected leaps", "How many teammates should leap to you in each Phase 3 section.");
        d.put("s1 leaps", "Teammates expected to leap to you in section 1. 0 turns it off.");
        d.put("s2 leaps", "Teammates expected to leap to you in section 2. 0 turns it off.");
        d.put("s3 leaps", "Teammates expected to leap to you in section 3. 0 turns it off.");
        d.put("s4 leaps", "Teammates expected to leap to you in section 4. 0 turns it off.");
        d.put("core leaps", "Teammates expected to leap into the core while you are inside it; one who lands anywhere in the core counts, not only near you. 0 turns it off.");
        d.put("relic leaps", "Teammates expected to leap to you in Phase 5. 0 turns it off.");
        d.put("s1 counter", "Counts leaps to you in section 1. Off keeps its number for later.");
        d.put("s2 counter", "Counts leaps to you in section 2. Off keeps its number for later.");
        d.put("s3 counter", "Counts leaps to you in section 3. Off keeps its number for later.");
        d.put("s4 counter", "Counts leaps to you in section 4. Off keeps its number for later.");
        d.put("core counter", "Counts leaps into the core while you are inside it.");
        d.put("relic counter", "Counts leaps to you in Phase 5 for the relics.");
        d.put("mage counter", "Phase 5: after the relic count fills and you leave that spot, or on the mage leap spot, waits for 1 leap.");
        d.put("detection", "Counts a teammate as leaping to you when they cover the Jump Distance quickly and land within the Leap Radius (in the core, anywhere inside it).");
        d.put("leap radius", "How close to you, in blocks, a teammate must land to count (1-8). Not used in the core, where any landing inside the core counts.");
        d.put("jump distance", "Blocks a teammate must travel quickly for the arrival to count as a leap (3-20).");
        d.put("alert", "What happens when the expected number of teammates have leaped to you.");
        d.put("leap alert title", "Shows a screen title when everyone has leaped to you.");
        d.put("leap alert sound", "Plays a sound with the title.");
        d.put("alert text (& color codes)", "The title text; & color codes work.");
        d.put("counter hud", "Shows how many teammates have leaped to you, like 1/4.");
        d.put("leap hud", "Shows the leap count on screen while you are on a countable section.");
        d.put("show at zero", "Shows the count at 0 before the first teammate has leaped to you.");
        d.put("terminal highlight", "Outlines P3 terminals you have not done yet.");
        d.put("device highlight", "Outlines P3 devices you have not done yet.");
        d.put("highlight style", "How the highlight is drawn: outline, filled, or both.");
        d.put("highlight line width", "Thickness of the highlight outline.");
        d.put("show all", "HUD editor: show every element, even ones not on screen right now.");
        d.put("45° walk angle", "Walk and run nodes move diagonally, which is about 2% faster than straight.");
        d.put("continue into next section", "Starts the next section's chain automatically when a chain finishes.");
        d.put("show node numbers", "Shows each node's number on its label, as used by /ap3 delete <n>.");
        d.put("label scale", "Size of the labels above AP3 nodes.");
        d.put("label height", "How many blocks above the node its label floats.");
        d.put("edit node", "This node's own settings; its number is its position in the chain.");
        d.put("move to my position", "Moves this node to where you stand and look (/ap3 replace <n>).");
        d.put("set look to mine", "Points this node the way you are looking without moving it (/ap3 replace <n> look).");
        d.put("corridor", "Line / Axis Line: the length and width the node stays active over.");
        d.put("travel", "Walk / Run: how far the node moves you, without turning your camera.");
        d.put("node wait ms", "Milliseconds this Wait node stands still.");
        d.put("leap target", "Who this Leap node leaps to: the Fast Leap target, a class, or an exact player name.");
        d.put("leap class", "The class this Leap node leaps to.");
        d.put("leap ign", "The exact player name this Leap node leaps to.");
        d.put("leap detector", "Waits until this many teammates have leaped to you.");
        d.put("leap count", "How many teammates must leap to you before the chain moves on.");
        d.put("breaker blocks", "The blocks this Breaker node breaks, in order, up to 16.");
        d.put("clear breaker blocks", "Removes every block from this Breaker node.");
        d.put("node color", "This node's own marker color, overriding the type color.");
        d.put("use type color", "Resets this node to its type's color.");
        d.put("delete node", "Removes this node from the chain (/ap3 delete <n>).");
        d.put("re-place last chain node key", "Keybind that moves the last node in this section's chain to where you stand and look.");
        d.put("invert scroll", "Flips the wheel direction for scrolling and nudging tooltips.");
        d.put("lines per scroll", "How many tooltip lines one wheel notch moves (1-10).");
        d.put("show enchants below max level", "Also lists the enchants the item has below their highest level (name, level -> max) while the Show Key is held. Ultimates are left out.");
        d.put("hide enchant descriptions", "Removes the gray description lines under each enchant in item tooltips, leaving only the enchant names. Enchanted Books keep theirs unless the next switch is on.");
        d.put("also on enchanted books", "Also hides the description on an Enchanted Book.");
        d.put("border thickness", "How thick the waypoint's ring is drawn.");
        d.put("only send once per run", "When on, sends at most once per dungeon run.");
        d.put("color", "Color used for this element.");
        d.put("+ add timer", "Adds a new countdown timer to the list.");
        d.put("key", "Click, then press the key this entry uses; Backspace clears it.");
        d.put("duration", "How long this lasts: timer countdown length, or Mage beam lifetime in ticks.");
        d.put("test start", "Starts this timer now so you can see it on the HUD.");
        d.put("secrets hud", "Shows secrets found in your current room out of its total.");
        d.put("secrets text color", "Opens a color picker for the Secrets HUD text; type or paste a hex color there.");
        d.put("mimic killed msg", "Sends the message below to party chat when the Mimic dies.");
        d.put("mimic killed msg message", "Type the party chat message sent when the Mimic is killed.");
        d.put("prince killed msg", "Sends the message below to party chat when a Prince is killed.");
        d.put("prince killed msg message", "Type the party chat message sent when a Prince is killed.");
        d.put("bat killed msg", "Sends the message below to party chat when your Murkbat bonus-score bat is slain (Hypixel's \"A Bat has been slain. +1 Bonus Score\"). Each player's bat counts, so it is sent even if a teammate already called theirs.");
        d.put("bat killed msg message", "Type the party chat message sent when a bonus-score bat is killed.");
        d.put("send now", "Sends this row's score message to party chat right now.");
        d.put("starred mobs", "Highlights starred mobs and minibosses during dungeon clear.");
        d.put("bats", "Highlights secret bats during dungeon clear.");
        d.put("blood mobs", "Highlights the Watcher's blood mobs (red by default) for as long as they live, even if they walk out of the Blood Room.");
        d.put("fel skulls", "Highlights dormant Fel skulls lying by starred mobs (pink by default); once a room's starred mobs and those Fels are dead, its other Fel skulls until the room is cleared.");
        d.put("mimic", "Highlights the Mimic (purple by default) and, before it comes out, the trapped chest it hides in.");
        d.put("hide ghost mobs", "Hides dead mobs that stay standing: one that died as you warped in, one two casts of yours in a row go right through, and starred ones left in a room the map shows cleared. Back the moment the server updates one.");
        d.put("wither bosses", "Cheat build: highlights the F7/M7 wither bosses through walls.");
        d.put("line width", "Thickness of the drawn lines and box outlines.");
        d.put("box style", "How this card's boxes are drawn in the world: Outline, Fill, or Fill + Outline. Left click forward, right click back.");
        d.put("slot highlight style", "How this card's highlights on menu slots are drawn: Outline, Fill, or Fill + Outline. Left click forward, right click back.");
        d.put("fill opacity", "How see-through the fill of this card's boxes is, when its Box Style fills them.");
        d.put("range", "Maximum distance in blocks this feature reaches.");
        d.put("auto routes", "Cheat build: records what you do in a dungeon room and replays it when you land on its start node.");
        d.put("start from start node only", "ON: a route only starts when you land on its start node.");
        d.put("auto routes/master mode", "In a Master Mode floor, each crypt, Mimic and Prince kill step uses its weapon once and the route moves on, dead or not. Skip Kills (shown while One Try is on) skips those steps with no use at all. Other floors are unchanged.");
        d.put("auto routes/kill mimic", "After you click a trapped chest, kills the mimic straight down: the Hyperion once, the Spirit Sceptre until it dies (5 s at most), or Both: the Hyperion first, then the Spirit Sceptre if the mimic is still alive.");
        d.put("auto routes/bat weapon", "What a bat node (/ar add bat) uses straight down, again and again, until a secret bat dies near you after one of your uses. Both picks per node: the Hyperion when every bat is inside its blast, the Spirit Sceptre when one is out of range or your mana is low (needs both in the hotbar).");
        d.put("auto routes/bat attack time", "How long a bat node keeps using the Bat Weapon without a bat kill before the route moves on.");
        d.put("auto routes/crypt weapon", "What a crypt node (/ar add crypt) uses straight down until a crypt or prince of yours dies. Both picks per node: the Hyperion when every crypt mob is inside its blast, the Spirit Sceptre when one is out of range or your mana is low (needs both in the hotbar).");
        d.put("recording", "Cheat build: record a route with /ar start record and /ar stop record, or the keys under the buttons.");
        d.put("start recording", "Starts recording your movement, camera and actions in this room (/ar start record).");
        d.put("stop recording", "Stops recording and saves it as this room's route (/ar stop record).");
        d.put("open routes folder", "Opens the folder holding your routes file - the one JSON with every room's route, to edit or share.");
        d.put("reload routes", "Re-reads the routes file from disk (same as /ar reload).");
        d.put("auto routes/colors", "Cheat build: node marker colors in the world.");
        d.put("player cosmetics/colors", "How many colors the ribbon blends from your end to its tail: 2, or 3 with a Middle Color. Left or right click to switch.");
        d.put("ribbon trail/colors", "How many colors the ribbon blends from your end to its tail: 2, or 3 with a Middle Color. Left or right click to switch.");
        d.put("uniform color", "ON: all node markers use one color. OFF: each node type gets its own.");
        d.put("active node color", "Color of the node the route is heading for.");
        d.put("etherwarp color", "Marker color for etherwarp nodes.");
        d.put("dungeon breaker color", "Marker color for dungeon breaker nodes.");
        d.put("use item color", "Marker color for use-item nodes.");
        d.put("walk color", "Marker color for walk nodes.");
        d.put("await color", "Marker color for Await nodes.");
        d.put("start color", "Marker color for start nodes.");
        d.put("rotate color", "Marker color for rotate nodes.");
        d.put("unsneak color", "Marker color for unsneak nodes.");
        d.put("command color", "Marker color for command nodes.");
        d.put("render style", "Cheat build: how node markers are drawn, plus line thickness and height.");
        d.put("auto routes/style", "Outline, Fill, Fill + Outline, or Cylinder markers.");
        d.put("auto routes/breaker block display", "In edit mode (/ar edit db), Highlight draws a breaker node's blocks normally and Waypoint through walls; white is standing, red broken (cheat build only).");
        d.put("auto routes/breaker block style", "Draws a breaker node's blocks in edit mode as outlines, filled boxes, or filled boxes with an outline (cheat build only).");
        d.put("thickness", "Line thickness of the node markers, 1-8.");
        d.put("keybinds", "Cheat build: bind one key per /ar command; click a row and press a key.");
        d.put("start recording key", "Same as /ar start record.");
        d.put("stop recording key", "Same as /ar stop record.");
        d.put("add etherwarp node key", "Adds an etherwarp node (same as /ar add ew).");
        d.put("add dungeon breaker node key", "Adds a dungeon breaker node (same as /ar add breaker).");
        d.put("add use item node key", "Adds a node that uses your held item (same as /ar add use).");
        d.put("add walk node key", "Adds a walk node where you stand; it sprints the way you were facing (same as /ar add walk).");
        d.put("add superboom node key", "Adds a superboom node (same as /ar add boom).");
        d.put("also when in blast range", "Also swaps when the block you click is no target but a Superboom placed there would blow one up (3 blocks from the face you hit).");
        d.put("auto superboom", "Left click a cracked stone brick wall in a dungeon with anything in hand: swaps to your Superboom TNT for the click, then back. Not for wither or blood doors.");
        d.put("add path node key", "Adds a path node (same as /ar add path); the first of each pair etherwarps to the second.");
        d.put("clear room route key", "Deletes this room's whole route (same as /ar clear).");
        d.put("list nodes key", "Prints this room's nodes in chat (same as /ar list).");
        d.put("delete nearest node key", "Deletes the Auto Routes node you stand clearly nearest (same as /ar delete with no number).");
        d.put("undo last node key", "Undoes the last add, delete, edit or clear (same as /ar undo; in the AP3 tab, /ap3 undo).");
        d.put("redo last change key", "Re-applies the last Auto Routes change you undid (same as /ar redo).");
        d.put("redo chain change key", "Re-applies the last AP3 change you undid (same as /ap3 redo).");
        // The Auto Routes node editor (/ar edit <n>), scoped so its generic labels cannot collide with a tab's.
        d.put("ar edit/type", "The node's type: boom, breaker, etherwarp, use, walk, path, crypt, bat, jump, align or unsneak. Changes with your next edit here, or when you close the editor.");
        d.put("ar edit/jumps", "How many times this jump node jumps, 1 to 20. Left click adds one, right click takes one away.");
        d.put("ar edit/start node", "Makes this the room's start node. Only one node can be, so this takes it off the old one.");
        d.put("ar edit/await secrets", "How many secrets this node waits for before it fires, 0 to 4. None means it fires at once.");
        d.put("ar edit/await crypts", "How many crypt or prince kills this node keeps attacking for, up to 4. None means one.");
        d.put("ar edit/await bats", "How many bat kills this node keeps attacking for, up to 4. None means one.");
        d.put("ar edit/width", "How wide the box that sets this node off is, in blocks. It turns with the room.");
        d.put("ar edit/length", "How long the box that sets this node off is, in blocks. It turns with the room.");
        d.put("ar edit/x -1", "Moves the node one block west, onto that block's center.");
        d.put("ar edit/x +1", "Moves the node one block east, onto that block's center.");
        d.put("ar edit/z -1", "Moves the node one block north, onto that block's center.");
        d.put("ar edit/z +1", "Moves the node one block south, onto that block's center.");
        d.put("ar edit/y -1", "Moves the node one block down.");
        d.put("ar edit/y +1", "Moves the node one block up.");
        d.put("ar edit/look from me", "Fills yaw and pitch from where you look.");
        d.put("ar edit/item from hand", "Fills the Use Item from the item in your hand.");
        d.put("ar edit/pick blocks", "Saves, then turns on breaker edit mode for this node: right-click blocks to add, shift-right-click to remove.");
        d.put("ar edit/clear blocks", "Removes every block from this breaker.");
        d.put("ar edit/back", "Closes the editor. Every change is already saved; /ar undo reverts the last one.");
        d.put("ar edit/go to", "Saves, then etherwarps you to the node with the Interactive Map's pathfinder and turns on edit mode there.");
        d.put("ar edit/delete", "Deletes this node. Press again to confirm; /ar undo brings it back.");
        d.put("ar edit/confirm delete", "Deletes this node now. /ar undo brings it back.");
        d.put("ar edit/re-plan path", "Plans this pair's etherwarps again now and saves them, replacing the saved ones.");
        d.put("stop route key", "Stops the running Auto Route and releases every key (same as /ar stop).");
        d.put("reload routes file key", "Re-reads the routes file from disk (same as /ar reload).");
        d.put("breaker edit mode", "Right-click blocks to add them to the breaker node, shift-right-click to remove (same as /ap3 edit db).");
        d.put("list chain in chat", "Prints this section's nodes in chat (same as /ap3 list).");
        d.put("add node", "Adds a node at your feet in the chain for the boss area you are standing in.");
        d.put("add line node", "Aligns you to the center of the node, sideways only.");
        d.put("add axis line node", "Like a Line node, but aligns against the nearest solid wall.");
        d.put("add leap detector node", "Waits until teammates have leapt to you (same as /ap3 add leapdetector).");
        d.put("add breaker node", "Breaks the blocks you pick with Breaker Edit Mode (same as /ap3 add breaker).");
        d.put("add wait node", "Adds a wait node using the milliseconds in the box beside it (same as /ap3 add wait <ms>).");
        d.put("add line node key", "Keybind for /ap3 add line.");
        d.put("add axis line node key", "Keybind for /ap3 add axisline.");
        d.put("add walk (no turn) node key", "Keybind for /ap3 add walk.");
        d.put("add run (no turn) node key", "Keybind for /ap3 add run.");
        d.put("add leap node key", "Keybind for /ap3 add leap.");
        d.put("add leap detector node key", "Keybind for /ap3 add leapdetector.");
        d.put("add terminal node key", "Keybind for /ap3 add terminal.");
        d.put("add wait node key", "Keybind that adds a Wait node using the last ms typed in the Wait ms box.");
        d.put("add stop node key", "Keybind for /ap3 add stop.");
        d.put("add look node key", "Keybind for /ap3 add look.");
        d.put("add breaker node key", "Keybind for /ap3 add breaker.");
        d.put("breaker edit mode key", "Keybind that toggles Breaker Edit Mode - same as /ap3 edit db.");
        d.put("list chain key", "Keybind for /ap3 list.");
        d.put("delete last chain node key", "Keybind that deletes the last node in this section's chain.");
        d.put("clear chain key", "Keybind for /ap3 clear.");
        d.put("reload chains file key", "Keybind for /ap3 reload.");
        d.put("stop chain key", "Keybind for /ap3 stop. Works even with AP3 off.");
        d.put("edit classes", "Opens the Leap Order editor (the same screen as /leaporder): pick your class, then set each teammate's class and leap spot.");
        d.put("current party", "Lists your party and their classes; click Override to set a different class.");
        d.put("override", "Left click cycles this player's class override, right click goes back.");
        d.put("remove override", "Removes this player's override.");
        d.put("other overrides", "Overrides for players who aren't in your current party.");
        d.put("add by name", "Type an IGN and pick a class to override someone not in the party.");
        d.put("ign", "The player's exact in-game name; case doesn't matter.");
        d.put("override class", "Left click cycles the class given to the typed IGN, right click goes back.");
        d.put("add override", "Saves the typed IGN with the chosen class.");
        d.put("terminal triggerbot", "Cheat build: opens the terminal your crosshair is on during F7/M7 P3.");
        d.put("ground only", "Cheat build: only opens terminals while you're on the ground.");
        d.put("leap delay", "Cheat build: Terminal Aura waits after you leap before opening terminals.");
        d.put("pause on movement keys", "Cheat build: Terminal Aura holds off while you hold a movement key "
                + "(WASD or jump). Reads the keys, not your velocity, so walking into a wall still counts and "
                + "being knocked about does not. Sneak is not one of them.");
        d.put("leap delay time", "Cheat build: how long Terminal Aura waits after a leap, 0.1-5.0 seconds.");
        d.put("etherwarp waypoints/through walls", "Draws your /ew waypoint boxes through blocks. Off: you see a box only where nothing is in front of it.");
        d.put("diagnostic logging", "Logs held-map changes to the log file, for map research only.");
        d.put("dump held map now", "Saves the raw data of the map you are holding to a dump folder.");
        d.put("funny map", "Cheat build: the Dungeon Map draws every room the mod has scanned, not just what your hotbar map shows. Rooms you have not been in are darkened by Darken Unexplored. Off, it is the normal map.");
        d.put("show mimic room", "Cheat build, Funny Map: tints the room the mimic's trapped chest is in before anyone opens it. Without it a room still turns red once you kill the mimic there.");
        d.put("mimic room color", "Cheat build: the mimic room's tint. Its alpha is how strongly it is blended over the room's own color (20% red by default).");
        d.put("extra info overlay", "Shows two rows under the Dungeon Map: score, secrets for S+ and crypts, then deaths and the bonus kills - M Mimic, P Prince, B Murkbat bat. Works with Score Calculator off.");
        d.put("extra info scale", "Size of the Extra Info text under the Dungeon Map, 0.5x to 2x. 1x is the largest size that still fits two rows at the map's default size. A row too wide for the map at that size moves its last fields onto another row.");
        d.put("wither door outline", "Draws an outline round each locked wither door on the map, in the color and thickness below. Off by default: wither doors are plain black.");
        d.put("wither door outline color", "Color of the outline round a locked wither door on the map. It follows the menu theme until you pick one.");
        d.put("wither door outline thickness", "How thick the wither door outline is, 1 to 4 px (2 by default).");
        d.put("etherwarp waypoints/import odin from clipboard", "Adds an Odin waypoint export to your own waypoints: copy the export, its JSON or the file's path first.");
        d.put("etherwarp waypoints/etherwarp waypoints", "Use /ew waypoint add [name] to mark the block you stand on with a box.");
        d.put("clear all", "Removes every etherwarp waypoint added this run.");
        d.put("necron", "Shows a 3s countdown for Necron dropping in during F7/M7 P4.");
        d.put("goldor", "Shows Goldor's repeating damage tick countdown during P3; it reads 0 on the hit and resyncs on every hit it sees.");
        d.put("ticks (vs seconds)", "Shows timers in game ticks when ON, in seconds when OFF.");
        d.put("symbol", "Adds a unit symbol after each timer value.");
        d.put("show prefix", "Shows the timer's name before each value.");
        d.put("goldor start", "Shows a countdown from Storm's death to the start of P3.");
        d.put("maxor start", "Shows a countdown from Maxor's opening line to the start of P1.");
        d.put("announce in chat", "Posts a private chat message only you can see when this happens.");
        d.put("terminal solve times", "Shows how long you had each terminal open after you finish it.");
        d.put("terminal/device splits", "Adds section and phase times to every terminal, device and lever completion line in P3.");
        d.put("melody lost in splits", "Adds the time each P3 section lost to Melody under the Split Timers rows, and the total. Counts only when a section's LAST objective was a Melody terminal: that completion minus the one before it. Shown only when something was lost.");
        d.put("melody lost hud", "A movable HUD with S1 to S4 and the total time lost to Melody. A section counts only when its last objective was a Melody terminal; a Melody finished earlier, or a device or lever last, adds nothing.");
        d.put("melody lost per phase", "After a P3 section ends with a Melody terminal as its last objective, one chat line (client side only) says how long that Melody held the section up and who had it.");
        d.put("melody lost overall", "When Goldor's last section (S4) ends, one chat line (client side only) with the total time lost to Melody and each section's share.");
        d.put("melody lost party chat", "When Goldor's last section (S4) ends and some time was lost to Melody, sends one party chat line (/pc) with the total and each section's share. Off by default.");
        d.put("terminal breakdown", "At the end of P3 (when the core opens), one chat line per player: how many terminals, devices and levers each did. Works with Terminal Timers on.");
        d.put("simon says time", "Shows how long the Simon Says device took after you solve it.");
        d.put("opacity", "How see-through this element is, from faint to fully solid.");
        d.put("show in hotbar", "Also draws rarity backgrounds behind items in your hotbar.");
        d.put("home button/youtube", "Opens Killer560's YouTube channel.");
        d.put("home button/sweat mode", "Enters sweat mode.");
        d.put("home/sweat mode", "Enters sweat mode.");
        // Discord Link (discordlink-1105) and Crash Reports' name rows.
        d.put("link discord", "Gets a one-time code (10 minutes) to type as /link code:<code> in killer560's Discord, which links this Minecraft account to your Discord.");
        d.put("new code", "Gets a fresh one-time code; the old one stops working.");
        d.put("link a different discord", "Gets a one-time code to link this Minecraft account to another Discord account instead.");
        d.put("copy /link command", "Copies /link code:<your code> so you can paste it in killer560's Discord.");
        d.put("home/check status", "Asks the relay whether this Minecraft account is linked to a Discord account, and to which.");
        d.put("home/unlink", "Deletes the link between this Minecraft account and your Discord on the relay.");
        d.put("include my minecraft name", "Puts your Minecraft name and UUID on a crash report, so killer560 can ask you about it. Off: the report says an anonymous player.");
        d.put("share extra data", "ON: sends anonymous game data that a signed request from killer560 asks for (like the dungeon maps you see and the names of players in your lobbies) under a random id made on this PC, with your mod version and build, at most once a day per request. Never accounts, tokens, keys, emails or chat. OFF: nothing is collected or sent.");
        d.put("include player names from lobbies", "ON: when a signed request asks for it, also sends the Minecraft names of players in your Hypixel lobbies, so name suggestions like /warpout's in Discord know more players. Names only: never your own, no lobby, stats or who saw them. They are kept without your random id, so Delete My Uploaded Data cannot take them back. OFF: no player name is collected or sent.");
        d.put("include account name and linked discord", "Adds your Minecraft name and the Discord you linked to your uploads, so we can ask you about them. Off (default): uploads carry the random id, never your name. Never sent with Streamer Mode on.");
        d.put("delete my uploaded data", "Asks the relay to delete everything this PC's random id has uploaded, and drops what is waiting here. Works with the switch off too.");
        d.put("include my discord", "With your Minecraft name on, also names the Discord you linked in Discord Link (no ping). Not linked: nothing is added."); 
        d.put("home/skyblock only", "Pauses the Skyblock features while you're not on Hypixel Skyblock or p3sim. General ones such as the chat features, Zoom, Freecam and the Profile Viewer keep working.");
        d.put("skyblock only", "Limits this feature to Hypixel Skyblock and p3sim.");
        d.put("video browser", "Shows YouTube Shorts in a small window pinned over Minecraft (Windows only).");
        d.put("play/pause", "Keybind that plays or pauses the current Short.");
        d.put("shadow assassin alert", "Shows a title and plays a sound when a Shadow Assassin teleports behind you.");
        d.put("secret sound", "Plays a sound when you collect a dungeon secret.");
        d.put("sound", "Which sound Secret Sound plays; left click cycles forward, right click back.");
        d.put("play sound", "Previews the selected secret sound.");
        d.put("ragnarock", "Alerts and timers for the Ragnarock Axe.");
        d.put("cast alert", "Shows a 'Casted Rag' title when your Ragnarock Axe cast goes off.");
        d.put("cancel alert", "Shows a title and plays a sound when your Ragnarock cast is canceled.");
        d.put("strength message", "Posts a chat message with how much strength your Ragnarock cast gave.");
        d.put("announce in party", "Also sends the strength your Ragnarock cast gave to party chat.");
        d.put("buff timer hud", "Shows a HUD countdown of the Ragnarock strength buff.");
        d.put("buff ended alert", "Shows a title when the Ragnarock buff runs out.");
        d.put("m7 dragon alert", "In M7 P5, shows 'rag' and plays a tune when it is time to cast Ragnarock.");
        d.put("room alerts", "Plays a sound when a dungeon room is cleared or all its secrets are found.");
        d.put("chest profit", "Shows value, cost and profit next to dungeon reward chests and in Croesus.");
        d.put("include essence", "Counts essence rewards toward a chest's value.");
        d.put("croesus profit logger", "Logs every chest you claim and keeps session and all-time profit totals.");
        d.put("chat summary", "Posts a chat line with the profit and totals after each logged claim.");
        d.put("reset totals", "Clears the session and all-time profit totals.");
        d.put("auto croesus", "Claims the profitable chests of every unclaimed run from the Croesus menu (cheat build only).");
        d.put("min profit", "Auto Croesus skips runs whose best chest profits less than this many coins.");
        d.put("flipper/min profit", "AH flips that would make fewer coins than this are neither shown nor bought.");
        d.put("stop auto croesus", "Stops Auto Croesus right away.");
        d.put("open key", "Key that opens this feature's screen.");
        d.put("open search", "Opens the Storage Search screen right now.");
        d.put("search lore", "Also matches your search against item lore, not just the name.");
        d.put("include inventory", "Also lists matches from your inventory.");
        d.put("open on click", "Clicking a result opens the storage it is in and flashes the item's slot.");
        d.put("new route", "Creates a new empty route and selects it for editing.");
        d.put("import clipboard", "Imports a route from your clipboard and makes it active in this area.");
        d.put("export selected", "Copies the selected route to your clipboard in ColeWeight format.");
        d.put("route name", "Type the selected route's name (max 48 characters).");
        d.put("activate here", "Makes the selected route the one shown in the area you're in now.");
        d.put("deactivate here", "Stops the selected route showing in the current area.");
        d.put("nearest point", "Sets the next target to the point closest to you.");
        d.put("remove last point", "Removes the last point from the selected route.");
        d.put("clear points", "Removes every point from the selected route; click twice to confirm.");
        d.put("line to next", "Draws a line from your crosshair to the point you're heading to.");
        d.put("route lines", "Draws lines connecting all points of the active route in order.");
        d.put("start at nearest", "Starts a route at the closest point instead of point 1.");
        d.put("next point", "Highlight color for the current target point.");
        d.put("text scale", "Size of the point numbers and distance text.");
        d.put("add point", "Key that adds the block you're standing on as the next point of the active route.");
        d.put("remove last", "Key that removes the last point from the active route.");
        d.put("clear route", "Key that clears all points of the active route; press twice to confirm.");
        d.put("skip point", "Key that moves the active route on to the next point.");
        d.put("previous point", "Key that moves the active route back one point.");
        d.put("custom mage beam", "In dungeons, redraws every Mage beam as one clean colored line.");
        d.put("hide particles", "Hides the vanilla Mage beam's firework particles in dungeons.");
        d.put("beam color", "Color of the custom Mage beam line.");
        d.put("auto dialogue", "Cheat build: answers NPC dialogue with the only or green option (the first if none has a color), skipping anything that costs coins.");
        d.put("breaker aura", "Cheat build: in a boss fight only, breaks the blocks you picked with the Pick Block Key once they are in reach, while you hold a charged Dungeon Breaker.");
        d.put("blocks/cycle", "Cheat build: most blocks Breaker Aura breaks at once (1-5).");
        d.put("cooldown", "Minimum wait between two automatic actions.");
        d.put("pv link on join", "When someone joins your party in a dungeon queue or run, adds a clickable [PV] line under the join message that opens their profile viewer.");
        d.put("auto requeue", "Sends /instancerequeue automatically when a dungeon run ends.");
        d.put("requeue delay", "Seconds to wait (0-30) after the run ends before requeuing.");
        d.put("disable on leave/kick", "Skips the next auto requeue if someone leaves, is kicked or the party disbands.");
        d.put("party finder overlay", "Adds join highlights, member counts and player stats to the Party Finder.");
        d.put("ignore cata level", "Treats parties as joinable even if your Catacombs level is too low.");
        d.put("ignore class level", "Treats parties as joinable even if your class level is too low.");
        d.put("ignore own class", "Treats parties as joinable even if someone already picked your class.");
        d.put("joinable color", "Highlight color for parties you can join.");
        d.put("blocked color", "Highlight color for parties you cannot join.");
        d.put("member count", "Draws each party's member count on its head in the Party Finder.");
        d.put("count color", "Text color of the member count drawn on party heads.");
        d.put("tooltip stats", "Adds each member's Catacombs level, secrets and floor PB to party tooltips.");
        d.put("show missing", "Adds a line to party tooltips listing the classes nobody has picked.");
        d.put("pb mode", "Which personal best to show in tooltips: S, S+ or Both. Both shows S+, else S, else the fastest clear at any score in gray.");
        d.put("rank name colors", "Colors member names by Hypixel rank instead of dungeon class.");
        d.put("custom style", "Type the member line format for Custom style, using placeholders and & color codes.");
        d.put("freelook", "F5 cycles to the backward view and back in one press; hold the Pan Key to swing the camera without turning you.");
        d.put("freelook/mode", "Hold: the backward view lasts while F5 is held. Toggle: each F5 press switches it on or off. F5 is whatever key is bound to Toggle Perspective in Controls.");
        d.put("freelook/pan key", "Key or mouse button to hold to pan the camera around you with the mouse. Works in any view; from first person it shows the normal third-person view while held. Esc while binding clears it.");
        d.put("strength", "How much of the previous frame is kept (0-100%); higher means longer trails.");
        d.put("dark mode/opacity", "How dark the tint is, from 1% (barely darker) to 80%.");
        d.put("mask invincibility", "HUD timers for Spirit Mask, Bonzo's Mask and Phoenix pet invincibility and cooldowns.");
        d.put("spirit", "Shows the Spirit Mask timer on the HUD.");
        d.put("bonzo", "Shows the Bonzo's Mask timer on the HUD.");
        d.put("phoenix", "Shows the Phoenix pet timer on the HUD.");
        d.put("auto swap", "Cheat build: when a mask or Phoenix pops, swaps you onto the next one automatically.");
        d.put("channel", "Which Hypixel chat Mod Chat messages go through: PARTY or GUILD.");
        d.put("solver", "Shows the solution for this puzzle or device.");
        d.put("hit color", "Color of the i4 blocks you have already hit.");
        d.put("show predictions", "Also shows the aim dots between blocks; a spot disappears once a block beside it is hit.");
        d.put("prediction color", "Color of the i4 Solver's aim dots.");
        d.put("auto i4", "Cheat build: aims at and shoots each target on the i4 device while you hold your bow.");
        d.put("auto swap to bow", "Cheat build: swaps your hotbar to the selected weapon while on the i4 device.");
        d.put("auto mask", "Cheat build: puts on your next death item (Phoenix, then the mask in Order) after Storm dies. Uses the Auto Mask tab's Phoenix Route and Swap Step Delay.");
        d.put("only my head", "Draws only your own marker as a head; teammates are arrows, on the Dungeon Map, the Interactive Map and the leap menu's map.");
        d.put("show teammates", "Draws each teammate on the map where they stand: an arrow, or their head with Player Heads on.");
        d.put("recolor by class", "Colors teammate arrows by their class, and puts a faint ring of their class color around a teammate's Player Heads face; off, arrows are white and heads have no ring.");
        d.put("cell size", "Size of each map grid cell in pixels (4-16).");
        d.put("room labels", "Shows a label on each room of the map. One setting for both maps - the Dungeon Map and the Interactive Map always match.");
        d.put("label style", "What each room label shows: Checkmarks, Secrets, Room Name, or Room Name + Secrets. One setting for both maps.");
        d.put("secret waypoints", "Draws a colored box on every secret in rooms the mod has recognized.");
        d.put("proximity voice", "Voice chat with party members who also run the mod, louder the closer they are.");
        d.put("muted", "Stops sending your microphone to teammates.");
        d.put("blood camp", "Tracks the Watcher's blood mobs and predicts where each will land.");
        d.put("show overlay", "Draws a countdown box where each blood mob will settle, green when it is ready to hit.");
        d.put("aura", "Cheat build: acts on targets around you without needing to aim at them.");
        d.put("auto detect lag", "Times the Trigger Bot from the kill timer (which allows for your measured ping) instead of the countdown's own end.");
        d.put("trigger offset", "Cheat build: ticks from the kill timer to the Trigger Bot's click, -10 to 10: below 0 clicks early, above 0 late (+1 by default). Not used while Never Miss is on.");
        d.put("show all remaining clicks", "Outlines every remaining Boulder tile at once instead of just the next one.");
        d.put("alternate path", "Uses the alternate 'hard' route set instead of the default 'easy' routes. Auto Ice Fill always walks the easy one.");
        d.put("show ruled-out chests", "Also outlines chests in red once an NPC's line proves they are empty.");
        d.put("crosshair tracer", "Water Board Solver: one line from your crosshair to the lever to click next, in place of the lever-to-lever line.");
        d.put("show tracer", "Draws a line to the next target this solver highlights.");
        d.put("alt. timing", "Uses the alternate lever timings instead of the default ones.");
        d.put("hide other highlights while solving", "While you are in the Creeper Beams room and it is not solved, every other mod highlight (mob and door outlines, waypoints, boxes, other solvers) is hidden so only this solver shows. They come back the moment the room is solved or you leave it. Etherwarp, Auto Routes, AP3 and Pathfinding drawings stay.");
        d.put("hide completed beams", "Hides the game's beam between two lanterns once they are joined the way this solver pairs them. A pair joined any other way keeps its beam.");
        d.put("show order lines", "Draws lines connecting the next few blazes in kill order.");
        d.put("show invuln timer", "Shows a HUD countdown of Livid's opening invulnerability.");
        d.put("spirit leaps at least", "Warns if you carry fewer Spirit Leaps than this (Off = not checked, 16 at most, the default). Sacks are not visible to the mod, only your inventory.");
        d.put("superboom tnt at least", "Warns if you carry fewer Superboom TNT than this (Off = not checked, 64 at most, the default).");
        d.put("decoys at least", "Warns if you carry fewer Decoys than this (Off = not checked, 64 at most, the default).");
        d.put("warn on class change", "At the countdown, names each teammate whose class differs from the previous run's party Kit Check saw this game session.");
        d.put("warn on duplicate class", "At the countdown, names a class two or more teammates play. A player who was already a duplicate of that class last run is not warned about again, and nothing is said while you use a custom Leap Order (a non-Odin default order or hand-moved spots). Works with Kit Check off too.");
        d.put("arrows at least", "Warns if your quiver holds fewer arrows than this (Off = not checked, 300 at most, the default).");
        d.put("check god potion", "Warns if the tab list shows effects but no God Potion among them. Nothing is said while the tab list has not loaded.");
        d.put("check booster cookie", "Warns if the tab list says your Booster Cookie is not active.");
        d.put("mini mode", "Draws the panel at half size with smaller item icons.");
        d.put("item counts", "Shows stack size numbers on items.");
        d.put("durability bars", "Shows durability bars and cooldown overlays on items.");
        d.put("pickup animation", "Plays the vanilla pop animation on an item when it is picked up.");
        d.put("hide when empty", "Hides the panel while all 27 main inventory slots are empty.");
        d.put("hide in screens", "Hides the panel while a menu or container is open.");
        d.put("format", "Switches the clock between 12 Hour (with AM/PM) and 24 Hour time.");
        d.put("label", "Puts 'Real Time: ' in front of the clock.");
    }

    private static void part2(Map<String, String> d) {
        d.put("text color", "Opens a color picker for the clock text.");
        d.put("text shadow", "Draws a drop shadow behind the text.");
        d.put("region", "Filters the time zone list to one region.");
        d.put("<", "Steps back to the previous region or time zone in the list.");
        d.put(">", "Steps forward to the next region or time zone in the list.");
        d.put("general", "Shows the general scoreboard settings.");
        d.put("lines", "Shows the Lines page: drag the scoreboard's lines into order, trash the ones you do not want, Add puts them back.");
        d.put("events", "Shows the Events page: which events can appear and their priority, top first.");
        d.put("hide vanilla scoreboard", "Hides Hypixel's normal sidebar while the custom one is shown.");
        d.put("custom lines", "ON builds the board from the Lines list; OFF only restyles the real lines.");
        d.put("text align", "Left, center or right alignment for normal scoreboard lines inside the box.");
        d.put("title align", "Left, center or right alignment for the title line(s).");
        d.put("footer align", "Left, center or right alignment for the footer line(s).");
        d.put("line spacing", "Extra pixels of space between scoreboard lines (0-10).");
        d.put("max party members", "Most party members listed under the Party line (1-25).");
        d.put("number style", "How value lines like Purse are laid out and colored.");
        d.put("hide empty lines", "Hides lines whose value is zero or missing.");
        d.put("hide irrelevant lines", "Hides lines and events that do not apply where you are.");
        d.put("hide double separators", "Skips a blank line right after another blank line.");
        d.put("hide edge separators", "Removes blank lines at the very top and bottom of the board.");
        d.put("show profile name", "Adds your Skyblock profile name to the Profile line.");
        d.put("party everywhere", "Shows the Party line on every island.");
        d.put("custom title", "ON uses your own title text; OFF shows the server's title.");
        d.put("title", "Your custom title text; use && for color codes.");
        d.put("footer", "Footer text at the bottom of the board; use && for color codes.");
        d.put("show all active events", "Lists every active event; OFF shows only the highest-priority one.");
        d.put("reset order", "Puts this list back to the default entries in the default order.");
        d.put("background color", "Opens a color picker for the scoreboard background. Under Theme Default the color comes from the mod menu's theme and only this color's opacity is used.");
        d.put("padding", "Pixels of space between the text and the edge of the box (0-20).");
        d.put("rounded corners", "Rounds the corners of the background and border.");
        d.put("corner radius", "How rounded the corners are, in pixels (1-20).");
        d.put("border", "Draws an outline around the scoreboard box (on by default).");
        d.put("border style", "Default draws the outline in your mod menu's accent color. Custom uses the Border Color and Bottom Color below. Left click goes forward, right click back.");
        d.put("border color", "Opens a color picker for the scoreboard outline. Used when Border Style is Custom.");
        d.put("open my profile", "Opens the profile viewer on your own Skyblock profile.");
        d.put("remember last page", "Reopens the profile viewer on the page you last used.");
        d.put("player stats hud", "Shows a HUD line with your health, mana and defense.");
        d.put("show health", "Includes current/max health (HP) in the Stat Bars HUD line.");
        d.put("show mana", "Includes current/max mana (MP) in the Stat Bars HUD line.");
        d.put("show defense", "Includes your defense (DEF) in the Stat Bars HUD line.");
        d.put("slot binds/bind key", "Press it over a slot, then over a second one, to bind the two; press it over a bound slot to remove its binds. While you hold it, click slots to link or unlink several, or drag from one slot to another to swap them once (one of the two on the hotbar).");
        d.put("remove", "Deletes this slot bind pair.");
        d.put("chat commands", "Auto-replies to ! commands like !coords and !ping in the chat channels enabled below.");
        d.put("party", "Answers ! commands posted in party chat, replying in party chat.");
        d.put("guild", "Answers ! commands posted in guild chat, replying in guild chat.");
        d.put("private", "Answers ! commands sent to you in private messages.");
        d.put("co-op", "Answers ! commands posted in co-op chat, replying in co-op chat.");
        d.put("wither key", "Highlights dropped Wither Keys (dark outline).");
        d.put("blood key", "Highlights dropped Blood Keys (red outline).");
        d.put("auto gfs/ender pearls", "Lets Auto GFS refill Ender Pearls (up to 16).");
        d.put("simulated ticks", "How far ahead the path is drawn, in ticks (5-120).");
        d.put("next page", "Key that goes to the next Loadout page.");
        d.put("previous page", "Key that goes to the previous Loadout page.");
        d.put("slot 1", "Key that clicks loadout slot 1 (top-left).");
        d.put("slot 2", "Key that clicks loadout slot 2.");
        d.put("slot 3", "Key that clicks loadout slot 3.");
        d.put("slot 4", "Key that clicks loadout slot 4.");
        d.put("slot 5", "Key that clicks loadout slot 5.");
        d.put("slot 6", "Key that clicks loadout slot 6.");
        d.put("slot 7", "Key that clicks loadout slot 7.");
        d.put("slot 8", "Key that clicks loadout slot 8.");
        d.put("slot 9", "Key that clicks loadout slot 9.");
        d.put("slot 10", "Key that clicks loadout slot 10.");
        d.put("slot 11", "Key that clicks loadout slot 11.");
        d.put("slot 12", "Key that clicks loadout slot 12 (bottom-right).");
        for (int slot = 1; slot <= 12; slot++) {
            d.put("loadout keybinds/slot " + slot + " mode", "What slot " + slot + "'s key does. Only In Menu: it clicks the"
                    + " loadout only while the Loadout menu is open. Open, Swap, Close: pressed anywhere (not while typing),"
                    + " it runs /loadouts, clicks this loadout once the menu opens, then closes the menu.");
        }
        d.put("/killer560", "Opens the mod menu: /killer560 and its subcommands. On by default; the other names below do the same.");
        d.put("/k", "Also opens the mod menu and every /killer560 subcommand as /k. Off by default; skipped if another mod already owns /k.");
        d.put("/k5", "Also opens the mod menu and every /killer560 subcommand as /k5. Off by default; skipped if another mod already owns /k5.");
        d.put("/k560", "Also opens the mod menu and every /killer560 subcommand as /k560. Off by default; skipped if another mod already owns /k560.");
        d.put("alternate prefix", "Lets a chat line that starts with the chosen character run a client command, like .pv Bob for /pv Bob. A first word that is not a mod command goes out as normal chat. Nothing is sent to the server.");
        d.put("character", "The character that stands in for the slash: . , ! - or #.");
        d.put("custom open command", "Typing exactly this in chat opens the mod menu, like .hi or /menu. It also takes mod commands (.hi bugreport), and a symbol at its start works as a prefix (.bugreport). Not sent to the server.");
        d.put("open loadouts key", "A key (or mouse button) that runs /loadouts from anywhere with no menu open. Needs Loadout Keybinds on. Esc while binding clears it.");
        d.put("ability key", "Key or mouse button that uses your class Ability.");
        d.put("ultimate key", "Key or mouse button that uses your class Ultimate.");
        d.put("command keybinds", "Keys that run common Skyblock menu commands for you.");
        d.put("pets", "Key that runs /pets. Backspace clears the bind.");
        d.put("storage", "Key that runs /storage. Backspace clears the bind.");
        d.put("armor wardrobe", "Key that runs /armor to open the armor wardrobe.");
        d.put("equip wardrobe", "Key that runs /equipment to open the equipment menu.");
        d.put("loadouts", "Key that runs /loadout to open the Loadouts menu.");
        d.put("stats", "Key that runs /stats. Backspace clears the bind.");
        d.put("dungeon hub", "Key that runs /warp dungeon_hub. Backspace clears the bind.");
        d.put("potion bag", "Key that runs /potionbag. Backspace clears the bind.");
        d.put("ignore case", "Makes the inventory search ignore upper and lower case.");
        d.put("refresh item catalog","Downloads the Skyblock item list again from Hypixel.");
        d.put("quiz first", "Dungeons Autopilot goes to the Quiz first (opening a wither door on the way), doing Ice Fill and rooms that fit between the answers and back for each one (needs Auto Quiz).");
        d.put("secret aura", "Clicks nearby dungeon secrets for you (cheat build only).");
        d.put("in boss", "Cheat build: the F7/M7 P3 boss levers - turns on the P3 Levers options below, and with Secret Aura on it also clicks the P3 levers when P3 Levers is off.");
        d.put("swing hand", "Swings your arm each time Secret Aura clicks something.");
        d.put("pause while sneaking", "Stops Secret Aura while you hold sneak.");
        d.put("skull range", "How close a Wither Essence skull or Redstone Key must be to be clicked, 2.1 to 4.5 blocks from your eyes to the edge of the block (default 4.5).");
        d.put("click cooldown", "Minimum time between Secret Aura clicks, 50-1000 ms.");
        d.put("spirit leaps", "Lets Auto GFS refill Spirit Leaps (up to 16).");
        d.put("superboom tnt", "Lets Auto GFS refill Superboom TNT (up to 64).");
        d.put("inflatable jerry", "Lets Auto GFS refill Inflatable Jerries (up to 64).");
        d.put("skip if none in inventory", "Auto GFS only refills items you already carry.");
        d.put("refill below", "Auto GFS refills an item when you hold less than this percent of a stack, 5-95%.");
        d.put("check every", "How often Auto GFS checks your inventory, in seconds (5-60).");
        d.put("on maxor enraged", "Auto Ult fires when the Maxor is enraged message appears.");
        d.put("on goldor factory destroyed", "Auto Ult fires when Goldor says you destroyed the factory.");
        d.put("click cookie", "Auto Chocolate Factory clicks the big chocolate item each action.");
        d.put("buy best upgrade", "Buys the upgrade with the best chocolate-per-second value once you can afford it.");
        d.put("claim stray rabbits", "Clicks stray rabbits in the factory menu when they appear.");
        d.put("auto time tower", "Activates the Time Tower whenever it has a charge.");
        d.put("upgrade delay", "How often Buy Best Upgrade checks and buys, 300-2000 ms.");
        d.put("chocolate factory helper", "Master switch for the legit Chocolate Factory helper. It only draws and alerts; it never clicks.");
        d.put("current chocolate", "Stats panel line for the chocolate you hold. Left click shows or hides it, right click moves it up.");
        d.put("this prestige", "Stats panel line for the chocolate made this prestige. Left click shows or hides it, right click moves it up.");
        d.put("time to prestige", "Stats panel line for how long until you can prestige. Left click shows or hides it, right click moves it up.");
        d.put("blank line 1", "Stats panel line for an empty spacer line. Left click shows or hides it, right click moves it up.");
        d.put("blank line 2", "Stats panel line for an empty spacer line. Left click shows or hides it, right click moves it up.");
        d.put("blank line 3", "Stats panel line for an empty spacer line. Left click shows or hides it, right click moves it up.");
        d.put("blank line 4", "Stats panel line for an empty spacer line. Left click shows or hides it, right click moves it up.");
        d.put("blank line 5", "Stats panel line for an empty spacer line. Left click shows or hides it, right click moves it up.");
        d.put("per second", "Stats panel line for chocolate per second. Left click shows or hides it, right click moves it up.");
        d.put("per minute", "Stats panel line for chocolate per minute. Left click shows or hides it, right click moves it up.");
        d.put("per hour", "Stats panel line for chocolate per hour. Left click shows or hides it, right click moves it up.");
        d.put("per day", "Stats panel line for chocolate per day. Left click shows or hides it, right click moves it up.");
        d.put("chocolate multiplier", "Stats panel line for your chocolate production multiplier. Left click shows or hides it, right click moves it up.");
        d.put("barn", "Stats panel line for how full your Rabbit Barn is. Left click shows or hides it, right click moves it up.");
        d.put("time tower", "Stats panel line for the Time Tower's charges and state. Left click shows or hides it, right click moves it up.");
        d.put("full tower charges", "Stats panel line for when the Time Tower will have full charges. Left click shows or hides it, right click moves it up.");
        d.put("leaderboard position", "Stats panel line for your chocolate leaderboard position. Left click shows or hides it, right click moves it up.");
        d.put("best upgrade", "Stats panel line for the best upgrade and how long until you can afford it. Left click shows or hides it, right click moves it up.");
        d.put("raw per second", "Stats panel line for chocolate per second before the multiplier. Left click shows or hides it, right click moves it up.");
        d.put("chocolate to prestige", "Stats panel line for the chocolate still needed to prestige. Left click shows or hides it, right click moves it up.");
        d.put("available hitman eggs", "Stats panel line for the eggs Rabbit Hitman is holding for you. Left click shows or hides it, right click moves it up.");
        d.put("open hitman slots", "Stats panel line for the empty Rabbit Hitman slots. Left click shows or hides it, right click moves it up.");
        d.put("hitman slot cooldown", "Stats panel line for when the next Rabbit Hitman slot is ready. Left click shows or hides it, right click moves it up.");
        d.put("all hitman slots cooldown", "Stats panel line for when every Rabbit Hitman slot is ready. Left click shows or hides it, right click moves it up.");
        d.put("full hitman slots", "Stats panel line for when the Rabbit Hitman slots will be full. Left click shows or hides it, right click moves it up.");
        d.put("hitman claims", "Stats panel line for when you reach 28 Rabbit Hitman claims. Left click shows or hides it, right click moves it up.");
        d.put("rabbit hitman title", "Stats panel line for a Rabbit Hitman heading. Left click shows or hides it, right click moves it up.");
        d.put("panel lines ▶", "Opens the list of stats panel lines, to show, hide or reorder them.");
        d.put("panel lines ▼", "Folds the list of stats panel lines.");
        d.put("warn every", "How often the Upgrade Warning repeats. Left click forward, right click back.");
        d.put("barn spaces left", "How few free Rabbit Barn spaces set off the Barn Full Warning.");
        d.put("barn warning only in hunt", "Only warns about a full barn while Hoppity's Hunt is running.");
        d.put("repeat golden sound", "Keeps repeating the alert sound while a golden stray rabbit is in the menu.");
        d.put("flash for every stray", "Flashes the screen for every stray rabbit instead of only the special ones.");
        d.put("stray timer ding", "Dings each second once the stray timer is under this many seconds. 0 means no ding. Left click forward, right click back.");
        d.put("keep menu open for timer", "Stops the factory menu closing while the stray timer is running.");
        d.put("reset stray tracker", "Clears the stray rabbit tracker's counts.");
        d.put("highlight best upgrade", "Outlines the upgrade with the best chocolate-per-second value green, and other upgrades you can afford yellow.");
        d.put("highlight strays", "Outlines stray rabbits gold while the factory menu is open.");
        d.put("stray alert", "Plays a ping and prints a chat line the moment a stray rabbit appears in the factory menu.");
        d.put("time tower reminder", "Outlines the Time Tower when it has a charge and is not running (no chat message).");
        d.put("hoppity egg timers", "A movable HUD with the six Hoppity eggs: each ready, found or ? when unknown, and when the next one spawns. Read-only.");
        d.put("egg extra info", "Adds the rest of Hoppity's info to the egg HUD: eggs spawned, time to the next egg, eggs left and the tracker totals.");
        d.put("egglocator tracer line", "Draws a line from your crosshair to the Egglocator's guess. Off leaves just the box and label on the guessed block.");
        d.put("hoppity tracker", "Counts the eggs you find, new rabbits and duplicates per hunt and in total, kept between sessions. Its totals show under Egg Extra Info.");
        d.put("egg esp", "Cheat build only. Boxes the hidden Hoppity's Hunt Chocolate Eggs through walls, gold for Breakfast, blue for Lunch, green for Dinner.");
        d.put("hide found eggs", "Egg ESP leaves out a meal's egg once you have found it, until that meal's next egg spawns.");
        d.put("extra stat counter","Shows chocolate per second, the chocolate you hold, your multiplier, and the best upgrade with how long until you can afford it, above the menu.");
        d.put("don't break secrets", "Cheat build only. The Dungeon Breaker (Breaker Aura, Auto Routes breaker nodes, your own click) never breaks a secret: chests, trapped chests, levers, Wither Essence and Redstone Key skulls. Fairy rooms are always left alone.");
        d.put("i hate diorite", "Turns Storm's diorite pillars into see-through glass in F7/M7 (cheat build only).");
        d.put("highlight frames", "Boxes every Arrow Align frame that still needs clicking.");
        d.put("crouch to override", "While Prevent Misclicks is on, sneaking lets a blocked click go through anyway.");
        d.put("solve time", "Posts how long Arrow Align took in chat when you finish.");
        d.put("aura range", "How far Aura can click a frame, in blocks from your eyes to the edge of the frame.");
        d.put("secret triggerbot", "Right-clicks a dungeon secret as soon as your crosshair is on it (cheat build only).");
        d.put("left click opens secrets", "In a dungeon, a left click on a chest, lever, Wither Essence or Redstone Key right-clicks it instead of mining it, whatever you hold (cheat build only).");
        d.put("swap to slot", "Switches to a chosen hotbar slot right before clicking a secret.");
        d.put("swap slot", "Hotbar slot (1-9) to switch to before clicking a secret.");
        d.put("notify me of updates", "Tells you once per launch, when you join a world, if a newer release of the mod exists.");
        d.put("auto update", "Installs new versions for you, on by default. It follows its Channel: Full Release or Beta (the newest dev build).");
        d.put("ban reports", "Off by default; skipping the first-launch tour without answering turns it on. If you get banned on Hypixel, sends one report to killer560's staff so they can tell whether the mod was the cause.");
        d.put("ban reports/auto report bans", "Off by default; skipping the first-launch tour without answering turns it on. If you're ever banned, sends killer560's staff: the ban message, your Minecraft name, the mod version, the features you had on and their settings, and this session's mod log. Taken out first: tokens, passwords, session IDs, API keys, your IP, other players' chat and the player names it knows. Once per ban.");
        d.put("auto update/channel", "Which release Auto Update follows: Full Release (the newest numbered release) or Beta (the rolling dev build, newer and less tested). Left click forward, right click back.");
        d.put("tell me about new features", "When an update brings new features, asks on the title screen whether to add them to this build.");
        d.put("add more modules", "Pick features to add to this build, or take some out. They change after a restart.");
        d.put("check now", "Checks your Auto Update channel right now and downloads the update if there is one. It installs when you close the game.");
        d.put("this build", "The commit this jar was built from, and its Minecraft version and variant. Auto Update compares the commit with the release's.");
        d.put("open menu key", "Key that opens this menu in game, when no screen is open and you are not typing. Click, then press a key; Backspace unbinds.");
        d.put("superpairs overview", "A panel beside the Superpairs board: every reward found (green once claimed, gray with only one tile seen), the powerups turned over, the pairs still to find (half-found ones plus up to how many wholly unseen) and the powerups still covered (exact when the board allows, otherwise an upper bound). Needs the solver or Auto E-Table on. Move it in Edit HUD Positions.");
        d.put("emergency cancel key", "Stops everything automatic at once: every macro, Auto Routes, AP3, Mimic Killer, the Interactive Map's warps, and holds every aura, triggerbot, Auto Terminals, the auto puzzles and Auto I4 until you press it again, change worlds or start a macro yourself (your Slot Binds, Pet Wheel and Loadout Keybinds still work). Click macros (Auto E-Table, Bazaar Flip, Auto Croesus, Auto Sell, Auto Anvil, Inventory Sorter, Storage Scan All) otherwise stop only on Escape; movement macros (Auto Fairy Souls, Dungeons Autopilot) also on a movement key or opening chat. Not counted while you type in chat or a menu. A key or a mouse button; click, then press it; Backspace unbinds.");
        d.put("edit hud keybind", "Key that opens the HUD editor, over any screen (a chest, Croesus, this menu) so its overlays can be placed where they sit. It does nothing while you are typing: chat, a rename, a sign or book, any search box.");
        d.put("hud scale", "Scales the HUD elements this mod draws, 5% to 300%. This menu and the mod's other screens follow it only from 50% up, and never past what fits your window.");
        d.put("edit bars", "Opens the bar editor: drag, resize and scale Health and Mana Bars' bars and texts (and in the Predefined layout, drop them on the areas round the hotbar). Edit HUD Positions does not show them.");
        d.put("mod & hud/snapping", "While dragging in Edit HUD or Edit Bars, boxes snap to line up with the things switched on below. Hold Alt while dragging to place freely.");
        d.put("mod & hud/show unseen", "Edit HUD also lists elements that are on but have not been on screen in the last 10 seconds (to arrange the P5 dragon timers from the hub, say). A switched-off element is never listed.");
        d.put("mod & hud/element edges", "Snap a box's edges to other boxes' edges.");
        d.put("mod & hud/element centers", "Snap a box's center to other boxes' centers.");
        d.put("mod & hud/screen edges", "Snap a box to the edges of the screen.");
        d.put("mod & hud/screen center", "Snap a box's center to the middle of the screen.");
        d.put("mod & hud/equal spacing", "Snap a box so the gap to its neighbor matches a gap already between two others.");
        d.put("auto scale (monitor)", "Keeps this mod's HUD elements and menus the same size relative to your window on any monitor and GUI Scale (on by default).");
        d.put("borderless fullscreen", "Stretches the window over the whole monitor without borders.");
        d.put("confine mouse in menus", "In borderless fullscreen, keeps the mouse inside the game window while a menu or chest is open. Chat, alt-tab and closing the menu let it go. Only in game: never on the title screen or other menus outside a world. Off by default.");
        d.put("display options/only in dungeons", "Confine Mouse In Menus acts only during a dungeon run.");
        d.put("fullbright", "Renders the world at full brightness in any light.");
        d.put("auto update/theme", "The colors of the \"updated to\" popup. Theme Default follows the mod menu's theme; or pick Amber, Dark, Light, Ocean, Viridian or your Custom colors for it alone.");
        d.put("auto update/change features", "Your jar holds only the features you picked. Opens the list: tick the ones to keep or add, press Apply, and the next start runs a jar of exactly those.");
        d.put("auto update/tell me about new features", "When an update has features your pick does not, a list of them opens on the title screen so you can add some; what you leave unticked is not offered again. Off: they are never offered.");
        d.put("window layout/theme", "The colors of the Window Layout picker. Theme Default follows the mod menu's theme; or pick Amber, Dark, Light, Ocean, Viridian or your Custom colors for it alone.");
        d.put("croesus/theme", "The colors the Dungeon Profit screen (/croesus) draws in. Theme Default follows the mod menu's theme; or pick Amber, Dark, Light, Ocean, Viridian or your Custom colors for this screen alone.");
        d.put("profit tracker/theme", "The colors /profit and the Experimentation Table profit screen draw in. Theme Default follows the mod menu's theme; or pick Amber, Dark, Light, Ocean, Viridian or your Custom colors for this screen alone.");
        d.put("swap accounts theme", "The colors of the title screen's Swap Accounts page and its proxy and session login pages. Theme Default follows the mod menu's theme; or pick Amber, Dark, Light, Ocean, Viridian or your Custom colors.");
        d.put("hide pause menu icons", "Removes the row of small icon buttons (Report Bugs, Give Feedback, Friends, Player Reporting) from the pause menu and closes the gap. Turn it off to get them back.");
        d.put("mods screen", "Lists every mod you have loaded, like Mod Menu: icon, name, version, authors, description and links, with a search box and Configure for mods that have a settings screen.");
        d.put("profile name", "Name for a new settings profile.");
        d.put("show profit", "Whose profit every profit tracker (/profit) counts: This Account (the default) or All Accounts.");
        d.put("profit data", "Shared Across Profiles (the default) shows profit recorded under any mod profile; Per Mod Profile only what the active profile recorded.");
        d.put("rank", "The tag shown in front of your name: keep the original, remove it, pick a Hypixel rank, or make your own. Left click forward, right click back.");
        d.put("save current as new", "Saves your current mod settings as a new profile.");
        d.put("load", "Applies this profile's settings right away.");
        d.put("export", "Zips this profile into the share folder and opens that folder, so you can send the zip to someone.");
        d.put("new blank profile", "Creates a profile with every setting off (named from the box above, or Blank). Your routes, waypoints, class picks, leap order and HUD layout come along; nothing changes until you Load it.");
        d.put("import profile (open folder)", "Opens the import folder. Drop a profile .zip in and it is imported within a couple of seconds, named after the file.");

        // Lever Aura (the In Boss part of the Secret Aura tab since 2026-10-15)
        d.put("p3 levers", "Flicks every P3 lever (S1 to S4, two each) once, as soon as it is in reach.");
        d.put("s2 levers early", "Also flicks S2's two levers before S2 opens.");
        d.put("secret aura/boss lever chat feedback", "Posts a local chat line for every P3 lever flicked here.");
        // Thorn
        d.put("spirit bear hud", "Shows Spirit Bear kill progress, spawn countdown and status in the F4/M4 boss.");
        d.put("show overkill", "Adds an Overkill line under the Spirit Bear HUD for wasted spirit kills.");
        d.put("overkill chat", "Posts each Spirit Bear's overkill count in chat when its ring resets.");
        d.put("thorn highlight", "Highlights Thorn during the F4/M4 fight.");
        d.put("thorn color", "Opens a color picker for the Thorn highlight.");
        d.put("spirit bear highlight", "Highlights the Spirit Bear during the Thorn fight.");
        d.put("spirit mob highlight", "Highlights the spirit animals in the Thorn fight.");
        d.put("spirit bow highlight", "Highlights the Spirit Bow that drops when the Spirit Bear dies.");
        d.put("spirit bear color", "Opens a color picker for the Spirit Bear highlight.");
        d.put("spirit mob color", "Opens a color picker for the spirit mob highlight.");
        d.put("spirit bow color", "Opens a color picker for the Spirit Bow highlight.");
        d.put("thorn esp style", "How Thorn highlights are drawn: Outline, Fill or Fill + Outline on the hitbox, Glow, or the Mob styles, which follow the mob's model; left click cycles forward, right click back.");
        d.put("thorn esp line width", "Outline thickness for the Thorn highlight boxes, 1-10.");
        d.put("thorn esp through walls", "Thorn highlights also show targets behind walls (cheat build only).");
        d.put("all mobs through walls", "Highlights every mob in the Thorn fight except bats, through walls, in the Spirit Mob color (cheat build only).");
        d.put("bats through walls", "Highlights the bats in the Thorn fight through walls, in the Spirit Mob color (cheat build only).");
        d.put("stun spot waypoints", "Draws your saved stun spot waypoints during the F4/M4 boss.");
        d.put("stun spot color", "Opens a color picker for stun-spot waypoints.");
        d.put("stun spot labels", "Shows each stun spot's name above its box.");
        d.put("class adaptive spots", "Shows only your class's stun spots, renumbered: Tank spots 3 and 2, Healer 1 and 2, Berserk 2; other classes none.");
        d.put("add stun spot here", "Saves a stun spot on the block you're standing on.");
        d.put("remove stun spots", "Opens the list of saved stun spots to remove any one of them.");
        // Score Calculator
        d.put("show breakdown", "Adds Skill, Explore, Speed and Bonus lines under the score.");
        d.put("secrets needed", "Shows how many more secrets you need for S+.");
        d.put("crypts", "Shows crypts (out of 5) on the score HUD.");
        d.put("deaths", "Shows team deaths on the score HUD.");
        d.put("score text shadow", "Draws the score HUD text with a shadow.");
        d.put("paul (ezpz)", "Sets whether Paul's EZPZ +10 bonus score counts: Auto, Force On or Force Off. On the alpha server Auto uses the mayor seen in its tab list or hub.");
        d.put("count blaze and tic tac toe from chat", "Counts Tic Tac Toe or Higher Or Lower (Blaze) as done for the score before the tab list shows it: Tic Tac Toe when Hypixel sends its solved line or its solver sees the game end in a win or a draw, Blaze when the Blaze Solver sees the last blaze of the room die with no fail line; either one also when a party member says in party chat that it is solved or done (a party message can be wrong). The tab list takes over once it shows the puzzle, and a fail line, a failed tab entry or an Architect's First Draft reset takes it back.");
        d.put("assume spirit pet", "Counts the first team death as -1 score, as if a player had a Spirit pet.");
        d.put("270 title", "Shows a title when your estimated score first reaches 270.");
        d.put("270 party message", "Sends the message below to party chat when your score first reaches 270.");
        d.put("300 title", "Shows a title when the estimated score first reaches 300 this run.");
        d.put("300 party message", "Sends the message below to party chat when your score first reaches 300.");
        d.put("score chat note", "Prints the run time and floor in your chat when the score reaches 270 and 300.");
        d.put("alert sound", "Plays a sound with the 270/300 title.");
        // Dungeon Extras
        // Custom Scoreboard (new options)
        d.put("exact skyblock minutes", "Makes the SkyBlock time tick every minute instead of every 10 minutes.");
        d.put("custom title off skyblock", "Uses your custom title instead of the server's scoreboard title off Skyblock.");
        d.put("unclaimed bits", "Shows your bits as bits/bits available.");
        d.put("powder display", "Powder line shows Available, Total or both.");
        d.put("perkpocalypse mayor", "Shows the temporary Perkpocalypse mayor while Jerry is mayor.");
        d.put("hide purse in dungeons", "Hides the Purse line inside the Catacombs.");
        d.put("separator between events", "Puts an empty line between each active event.");
        d.put("border softness", "Fades extra rings outside the border for a soft glow (0 = crisp edge).");
        d.put("background blur (restart)", "Blurs the game behind the scoreboard box (restart Minecraft to apply).");
        d.put("blur strength", "How far the background blur samples, in pixels.");
        d.put("min width", "Minimum width of the scoreboard box.");
        d.put("min height", "Minimum height of the scoreboard box.");

        // M7 Wither Dragons / King Relics / P5 splits
        d.put("spawn timers", "Shows each dragon's spawn countdown above its spawn point and on the HUD.");
        d.put("timer style", "How the dragon countdown reads: Milliseconds, Seconds or Ticks.");
        d.put("timer symbol", "Adds the unit (ms, s or t) after the dragon countdown.");
        d.put("dragon boxes", "Draws the wireframe spawn box of every dragon that isn't dead.");
        d.put("target tracer", "Draws a line to the priority dragon's spawn point while it spawns.");
        d.put("dragon health", "Shows each living dragon's health above it.");
        d.put("dragon title", "Shows a title on screen when a dragon starts to spawn.");
        d.put("title for", "Whether you get a spawn title only for your priority dragon or for every dragon.");
        d.put("title sound", "Plays a note-block ping along with the dragon spawn title.");
        d.put("dragon names", "Names dragons by color (Red) or by the buff they give (Power).");
        d.put("send dragon spawned", "Sends you a chat message each time a dragon spawns.");
        d.put("send time alive", "Sends you a chat message with how long each dragon stayed alive.");
        d.put("send ice sprayed", "Sends you a chat message with how many ticks after spawning a dragon was hit by Ice Spray.");
        d.put("send arrows hit", "Adds how many of your arrows hit your priority dragon to its death message.");
        d.put("send dragon counts", "Sends you a chat message naming each dragon as it counts as killed.");
        d.put("dragon priority", "Your priority dragon is always the one that spawns first. With this on, the Solo Priority class takes the one that spawns second instead.");
        d.put("first dragon only", "Sends the Solo Priority class to the second dragon only for the first two dragons; after them it goes with the team.");
        d.put("solo priority", "Which class takes the second of two spawning dragons, Tank or Healer.");
        d.put("king relics", "Helpers for the M7 Phase 5 relics: spawn countdown, cauldron highlight and placement times.");
        d.put("relic spawn timer", "Shows the countdown until the relics spawn on the HUD, started when Necron goes down.");
        d.put("relic spawn ticks", "Server ticks from Necron going down (his boss bar empties) to the relics spawning, 0-100.");
        d.put("highlight cauldron", "Boxes and beams the cauldron that matches the relic you are carrying.");
        d.put("cauldron tracer", "Also draws a line from you to that cauldron.");
        d.put("send place time", "Sends you a chat message with how long after the first relic pickup you placed your relic.");
        d.put("party relic summary", "Once all five relics are placed, sends you each relic's placement time and who picked it up.");
        d.put("p5 dragon lines", "Adds a Split Timers line for each dragon in M7 Phase 5.");
        d.put("p5 relic lines", "Adds Split Timers lines for the relic spawn and each relic being placed.");
        d.put("p5 lines position", "Draws the Phase 5 lines to the right of the splits or underneath them.");

        // Chunk Cache
        d.put("max cached chunks", "How many chunks to keep in memory, 500-20000.");
        d.put("clear cache", "Throws away every chunk cached for the current world.");

        // Fairy Souls / Auto Fairy Souls
        d.put("show path", "Draws the route line in the world.");
        d.put("target label", "Shows the destination's name and remaining distance above it.");
        d.put("path color", "Color of the route line.");
        d.put("target color", "Color of the destination box, beam and label.");
        d.put("visible path", "How many blocks of the route ahead of you are drawn brightly.");
        d.put("re-path after", "How far you can stray from the route before it is recalculated.");
        d.put("fairy souls", "Tracks which Fairy Souls you have found and guides you to the missing ones. Turning it off stops the guide.");
        d.put("fairy souls/show waypoints", "Boxes every missing Fairy Soul within 96 blocks.");
        d.put("fairy souls/show path", "Draws the route to the next soul in the world.");
        d.put("fairy souls/path mode", "Nearest guides you to the closest missing soul; Whole Island plans one route through all of them.");
        d.put("fairy souls/dim path", "Also draws the rest of the route faintly.");
        d.put("fairy souls/hud", "Shows how many Fairy Souls you have found on this island, and the distance to the next one.");
        d.put("mark all found (this island)", "Logs every fairy soul on this island as found, so the walker skips them.");
        d.put("reset this island", "Clears the found-soul log for this island. Click twice to confirm.");
        d.put("reset found souls (profile)", "Clears the found-soul log for every island. Click twice to confirm.");
        d.put("auto fairy souls", "Cheat build: walks the island's soul route and clicks each Fairy Soul, with your camera free. A movement key, Escape, opening chat or the Emergency Cancel Key (Home) stops it. Needs nothing else on.");
        d.put("auto fairy souls/auto walk", "Walks you from soul to soul. Off: you walk, it still clicks each soul you reach.");
        d.put("auto fairy souls/auto click", "Right-clicks each soul when it is in reach.");
        d.put("auto fairy souls/sprint", "Sprints where the path is clear; it still slows for corners and the soul at any speed.");
        d.put("auto fairy souls/free camera", "On: your camera stays where you point it while your character walks and turns. Off: you see the walk turning. Either way a movement key, Escape, the chat key or the Emergency Cancel Key stops it.");
        d.put("auto fairy souls/warp when stuck", "When it cannot get out on foot (or with a pearl or etherwarp it is allowed), it warps to this island's spawn and walks back to the soul once before skipping it.");
        d.put("start/stop key", "Starts or stops Auto Fairy Souls (it has no button).");

        // Terminal overlay colors
        d.put("panes color", "Highlight color for the Correct all the panes terminal.");
        d.put("starts with color", "Highlight color for matching items in the What starts with terminal.");
        d.put("select all color", "Highlight color for matching items in the Select all the [color] items terminal.");
        d.put("numbers next color", "Color of the slot you need to click next in the Numbers terminal.");
        d.put("numbers after next color", "Color of the slot after the next one in the Numbers terminal.");
        d.put("numbers 3rd color", "Color of the 3rd upcoming click in the Numbers terminal.");
        d.put("rubix left click color", "Color of Rubix panes you should left click.");
        d.put("rubix right click color", "Color of Rubix panes you should right click.");
        d.put("melody endpoint color", "Color of Melody's two fixed track endpoint panes in Custom GUI.");
        d.put("melody moving piece color", "Color of Melody's moving marker pane in Custom GUI.");
        d.put("melody button color", "Color of the real buttons you click in Melody's Custom GUI.");
        d.put("melody track color", "Color of Melody's static track background in Custom GUI.");
        d.put("panel background color", "Background color of the Custom GUI panel, always fully opaque.");
        d.put("panel border color", "Outline around the Custom GUI panel.");
        d.put("label text color", "Color of the small label drawn on highlighted slots.");
        d.put("rubix count text color", "Color of the click-count number in each Rubix cell.");
        d.put("reset colors", "Puts every terminal overlay color back to the default orange.");

        // Rag Axe
        d.put("channel countdown", "HUD line counting down the 3s channel until the Strength buff applies.");
        d.put("buff countdown", "HUD line counting down the 10s Ragnarock Strength buff.");
        d.put("cooldown countdown", "HUD line counting down the ability cooldown from your cast.");
        d.put("off cooldown alert", "Shows 'Ragnarock Ready' when the cooldown finishes.");
        d.put("also show title", "Rag prompts also show as a title, not just on the HUD.");
        d.put("skip tank/healer", "Hides the two M7 dragon rag prompts while you play Tank or Healer.");
        d.put("m7 wither king line", "Prompts you to rag when the Wither King's line plays, so the buff lands as P5 starts.");
        d.put("m7 dragon spawns", "Prompts you to rag just before each P5 dragon spawns.");
        d.put("m7 necron drop-down", "Prompts you to rag after Necron's entry line so the buff is up when he lands.");
        d.put("m7 storm (p2)", "Prompts you to rag after Storm's entry line so the buff is up when P2 starts.");
        d.put("f5/m5 livid", "Prompts you to rag near the end of Livid's invulnerability so the buff is up when he can be hit.");

        // Discord Rich Presence
        d.put("discord rich presence", "Shows Killer560's Mod on your Discord profile while the game is open.");
        d.put("hide details", "Shows only the mod name on Discord, nothing about where you are.");
        d.put("show island / area", "Shows your current SkyBlock island and area on Discord.");
        d.put("show dungeon info", "Shows your dungeon floor and boss phase on Discord while in Catacombs.");
        d.put("show elapsed time", "Shows an elapsed-time timer on your Discord profile.");
    }

    /** Custom Scoreboard's list editor (2026-10-07, the add / trash can / drag system). */
    private static void scoreboardEditor(Map<String, String> d) {
        d.put("open visual editor", "Opens the Custom Scoreboard editor: drag the lines on the board itself, add lines back from Not Active, and change its Settings.");
    }

    /** 2026-09-16 sweep: descriptions for the newer tabs that shipped without any. */
    private static void part3(Map<String, String> d) {
        // ---- shared cheat-build section headers ----
        d.put("cheat build - automation", "Cheat build: everything below automates clicks or aim for you, against Hypixel's rules.");
        d.put("cheat build - auto walking", "Cheat build: below this line the mod walks your character along the path itself.");
        d.put("cheat build - thorn", "Cheat build: Thorn extras below this line - highlights through blocks and Thorn Triggerbot.");

        scoreboardEditor(d);
        d.put("chunked stats", "Page for the stats in the combined Chunked Stats line: drag into order, trash, Add.");
        d.put("hide with tab list", "Hides the custom scoreboard while you hold the player-list key.");
        d.put("hide with chat open", "Hides the custom scoreboard while the chat box is open.");
        d.put("hide in menus", "Hides the custom scoreboard while any menu or screen is open.");
        d.put("outside skyblock", "What to show outside SkyBlock: the server's own sidebar (Vanilla) or a minimal custom board.");
        d.put("cache on island switch", "Keeps the previous board on screen briefly while a new island loads.");
        d.put("clickable lines", "Lets you click scoreboard lines that have a command to run it.");
        d.put("show number changes", "Briefly appends the change (+1200, -50) next to a number when it moves.");
        d.put("unknown line warning", "Off by default. Prints a chat note, once per kind of line, when the server shows a sidebar line this mod does not recognize. Every such line is always written to the log once.");
        d.put("date in lobby code", "Puts today's date in front of the lobby code line.");
        d.put("date format", "Which date format the lobby code line uses.");
        d.put("mayor perks", "Lists the current mayor's perks under the Mayor line.");
        d.put("next mayor timer", "Adds a countdown to the next mayor election to the Mayor line.");
        d.put("show minister", "Also lists the minister and their perk alongside the mayor.");
        d.put("magical power", "Adds your Magical Power total after the Maxwell power line.");
        d.put("compact tuning", "Shows your Maxwell tunings on one line instead of one per row.");
        d.put("tuning amount", "How many tunings to list (1-8) when Compact Tuning is off.");
        d.put("arrow amount", "Shows your quiver as a plain count or a percentage.");
        d.put("color arrow amount", "Colors the quiver count by how full it is.");
        d.put("max island players", "Adds the island's player cap to the Players line (e.g. 12/24).");
        d.put("party leader", "Marks the party leader in the party list.");
        d.put("stats per line", "How many chunked stats share one scoreboard row (1-10).");
        d.put("alpha footer", "Footer text shown instead of the normal one on the Alpha network.");
        d.put("gradient border", "Fades the border color from top to bottom.");
        d.put("border bottom color", "Bottom color of the border gradient.");
        d.put("chroma border", "A rainbow that flows diagonally round the border, top left to bottom right.");
        d.put("chroma speed", "How fast the chroma border flows, 1-20.");
        d.put("image background", "Draws background.png from the scoreboard image folder behind the board.");
        d.put("image opacity", "How solid the background image is, 5-100%.");
        d.put("reload image", "Re-reads background.png so file changes show up without a restart.");
        d.put("reload image (no background.png)", "No background.png yet - use Open Image Folder and drop one in first.");
        d.put("open image folder", "Opens the folder the scoreboard background image is read from.");

        d.put("interactive map", "Cheat build: full-screen dungeon map; click a room to etherwarp to it or start its secret route.");
        d.put("extra info", "Adds Crypts, bonus kills and secrets still needed for S+ to the map legend. Works with Score Calculator off.");
        d.put("map scale", "Size of the full Interactive Map, 1-10.");
        d.put("font scale", "Size of the room labels on both maps, 0.5x to 3x.");
        d.put("player heads", "Draws each player's skin face as their map marker instead of the arrow, turned so the top of the head points where they face.");
        d.put("names holding leap", "While you hold a Spirit Leap or Infinileap, every teammate's name shows under their marker on the Dungeon Map; off, no names.");
        d.put("player names", "When to show teammates' names by their markers: never, while holding a leap item, or always.");
        d.put("player marker size", "Size of the player arrows and heads on both maps, 0.5x to 3x.");
        // killer560, 2026-09-27: "the entire portion of interactive map is the teleport pathing" - no separate
        // "Teleport Pathing" toggle any more (its settings just sit under Interactive Map's own Automation
        // header now), and "Path Threads" is gone too - see EtherwarpPathfinder.threadsFor's own doc.
        d.put("interactive map/map mode", "Whether the map stays open until you press the key again (Toggle) or only while you hold it (Hold).");
        d.put("start key", "Cheat build: while the map is open, goes to the room under your cursor or runs its secrets.");
        d.put("flipper/start key", "Starts or stops this flipper while no menu is open. Click, then press a key; Escape clears it.");
        d.put("locked door key", "Cheat build: while the map is open, paths you to the nearest locked (wither) door.");
        d.put("face door on arrival", "Cheat build: turns you to look at a wither or blood door once pathing gets you there."
                + " An ordinary doorway leaves your camera as it was.");
        d.put("keep chunks loaded", "Cheat build: holds onto unloaded chunks so pathing can still route through rooms you left.");
        d.put("interactive map/ticks between etherwarps", "Cheat build: client ticks from one etherwarp of a map path to the next; 1 warps every tick.");
        // The Etherwarp tab (ZeroPingEtherwarpTab, killer560 2026-11-01: no explanation lines, every row explains itself on hover).
        d.put("path timeout", "Cheat build: how long the pathfinder may search before giving up, 0.2-1 s.");
        d.put("retarget mid-path", "Cheat build: pressing another room or door mid-path re-plans to the new goal.");
        d.put("double-press secrets", "Cheat build: pressing the Start Key twice quickly paths to the room's Auto Routes start node.");
        d.put("double-press window", "How long a second press on the same room still counts as a double press, 150-1000 ms.");
        d.put("interactive map/show etherwarp path", "Cheat build: draws a circle at each etherwarp hop of your queued path, joined by lines.");

        // ---- Auto Puzzles (cheat build) ----
        d.put("auto secret", "Cheat build: once every blaze is dead, walks to the nearest secret and auras it if it's a chest.");

        // ---- Auto Door Opener (cheat build) ----
        // killer560, 2026-09-27: Look At Door (its own camera-turn feature, and the now-stale "In Menus"/"On Key
        // Pickup" entries that went with it) is gone; "make it so triggerbot and aura only click the door the
        // second the key is grabbed ... rename it to auto door opener".
        d.put("auto door opener", "Cheat build: right-clicks a locked Wither or Blood door while you or a teammate holds its key, once every Retry Delay, until it opens.");
        d.put("retry delay", "Cheat build: the wait between two clicks on a door that has not opened yet, 100-2000 ms.");
        d.put("triggerbot delay", "Cheat build: how long your crosshair must stay on the door before Auto Door Opener's Triggerbot clicks it, 0-1000 ms (0 = at once).");

        d.put("hud", "Options for what the Score Calculator HUD shows.");
        d.put("formula", "Adjusts the score estimate for things the client cannot read, like Paul's EZPZ or a Spirit pet.");
        d.put("270 score alert", "Choose what happens when the estimated score first reaches 270: title, party message or chat note.");
        d.put("300 score alert", "Choose what happens when the estimated score first reaches 300: title, party message or chat note.");
        d.put("270 title text", "The title shown at 270 score; use & color codes (e.g. &a).");
        d.put("300 title text", "The title shown at 300 score; use & color codes (e.g. &a).");

        d.put("secret waypoints/show names", "Writes each secret's name above its waypoint in the waypoint's color.");
        d.put("scan all", "Opens every Ender Chest, backpack, wardrobe and pet page one by one so Storage Search remembers them.");
        d.put("show prediction", "On the computer's turn, outlines a square that is safe to click now (yellow by default): your best move whatever the computer replies. If the computer takes it, your best move is shown instead.");
        d.put("outline next stop", "Outlines where the silverfish should stop next on the ice path.");
        d.put("silverfish hitbox style", "Draws the silverfish hitbox as an outline, a see-through fill or both.");
        d.put("hide silverfish", "Stops drawing the silverfish itself so only its hitbox shows. Needs Show Silverfish Hitbox; the silverfish is still there.");
        d.put("tracer to best pad", "Draws a line to the teleport pad you should try next, in that pad's highlight color.");

        // ---- Thorn (F4/M4) ----
        d.put("spirit bear counter", "Shows how many Spirit Bears are left on your HUD.");
        d.put("thorn esp", "Highlights Thorn, the Spirit Bear, spirit mobs and the Spirit Bow drop.");
        d.put("stun spots", "Shows saved spots in the world where you stand to stun Thorn.");
        d.put("spirit bear", "Color of the Spirit Bear highlight.");
        d.put("spirit mob", "Color of the spirit mob highlights.");
        d.put("spirit bow", "Color of the Spirit Bow drop highlight.");

        d.put("menu theme", "Default keeps this overlay's own look. Or draw it in one of the menu's themes: Amber, Dark, Light, Ocean, Viridian, Custom, or any theme you saved. Left click goes forward, right click back.");
        d.put("start button menu theme", "Default keeps the Start buttons' own look. Or draw them in one of the menu's themes, including any you saved.");
        // ---- Levers in the boss (Secret Aura tab) ----
        d.put("section levers", "Also flicks the levers that open each P3 section (cheat build only).");
        d.put("timing & range", "Sets how far the boss-lever flicking reaches and how long it waits between flicks (cheat build only).");

        d.put("secret aura (dungeons)", "Clicks nearby secret chests, levers and Wither Essence for you in dungeons (cheat build only).");

        d.put("cast", "Alerts when you start, cancel or finish casting the Ragnarock Axe.");
        d.put("timers", "Shows countdowns for the axe's channel, strength buff and cooldown.");
        d.put("rag prompts", "Tells you when to start casting so the channel finishes on a boss moment.");
        d.put("prompt text", "Sets the text the rag prompts show; supports color codes.");

        d.put("dragon alerts", "Shows chat messages about the M7 dragons; only you see them.");
        d.put("starred mob", "Color of the starred-mob highlights.");
        d.put("bat", "Color of the secret-bat highlights.");
        d.put("wither", "Color of the Wither boss highlights (cheat build only).");
        d.put("display", "Chooses what the pathfinder draws: the path, route, target label and chat feedback.");
        d.put("island", "Shows which SkyBlock island the pathfinder has data for.");
        d.put("m7 phase 5 lines", "Adds split lines for M7 P5, one per dragon and per King relic.");
        d.put("memory", "How much of the chunk cache may stay in RAM.");
        d.put("last", "Summary of your latest tracked experiment session.");
        d.put("click again to reset", "Click again within 3 seconds to reset the profit totals.");
        d.put("status", "Shows whether Discord Rich Presence is connected.");
        d.put("what to show", "Chooses which details are shown on your Discord profile.");
        d.put("terminals to auto-click", "Chooses which terminal types are clicked automatically (cheat build only).");
        d.put("where it applies", "Limits the enlarged hitboxes to dungeons or the boss fight.");
        d.put("overlay colors", "Colors the terminal solver uses for its highlights.");
        d.put("active profile", "Shows which saved settings profile is loaded right now.");
        d.put("currently", "Shows the language currently selected; pick another below.");
        d.put("real item catalog", "Shows how many real SkyBlock items are loaded; press Refresh Item Catalog if none.");
        d.put("leaps", "Sets which teammates Fast Leap targets and which fire automatically (cheat build only).");
        d.put("< back", "Returns to the previous page.");
        d.put("session", "Croesus profit claimed since the game started.");
        d.put("all-time", "Croesus profit claimed across every session, saved to disk.");
        d.put("animations", "Cuts first-person item animations: swing, equip and idle sway.");
        d.put("both hands", "The position, size and rotation sliders apply to the item in either hand.");
        d.put("main hand", "The sliders below move only the main-hand item.");
        d.put("off hand", "The sliders below move only the off-hand item.");
        d.put("leap message", "Chat messages sent when you leap to someone.");

        // Party Commands

        // Item Protection
        d.put("protect item", "Stops protected items being dropped, sold, traded, salvaged, auctioned or thrown out of menus; each shows a small star.");
        d.put("protect key", "Keybind to add or remove the hovered item from the protected list.");
        d.put("item id fallback", "Protects items with no Skyblock UUID by item ID, which covers every copy.");
        d.put("auto-protect starred", "Treats dungeon-starred items as protected without listing them.");
        d.put("prevent hotbar drops", "Blocks the drop key while you hold a protected item.");
        d.put("confirm to force", "Lets you drop a protected item anyway by pressing drop several times, each within 3 seconds of the last.");
        d.put("block every drop", "Makes Prevent Hotbar Drops cover every hotbar item: the drop key, a drop click on a slot, and a click outside the window with it picked up. In a dungeon the drop key still works as your class ability.");
        d.put("block sound", "Plays a sound when a drop, sale or move is blocked, and a chime when you lock or protect something.");

        // Object Hider pack + Terminal QoL + Goldor Frenzy
        d.put("sheep", "Hides sheep inside dungeons.");
        d.put("explosion particles", "Hides the big explosion puff particles.");
        d.put("terminal solver/terminal protection", "Blocks your first click right after a terminal opens so it can't hit the wrong slot.");
        d.put("terminal solver/threshold", "How long after a terminal opens clicks are ignored, 100-700 ms.");
        d.put("terminal solver/subtract ping", "Takes your ping off the threshold so it stays right when your connection changes.");
        d.put("terminal solver/terminal drop key", "Stops your drop key from throwing your weapon while a terminal is open. Bind it below.");
        d.put("terminal solver/drop key", "The key that drops items while a terminal is open; press Backspace to leave it unbound.");
        d.put("terminal solver/send melody progress", "Posts \"Melody 1/3 - 33%\" style progress to party chat the moment you finish each Melody row, even with the terminal still open (F7/M7 boss only). The box below sets the message: {done} is the rows finished, {rows} the total and {pct} the percent; empty restores the default. Other mods read \"1/3\" or \"33%\" from this line, so a message with neither {done}/{rows} nor {pct} hides your progress from their displays.");
        d.put("terminal solver/melody keys", "Press 1-3 (1-4 on an old 4-row board) to click Melody's row buttons instead of using the mouse.");
        d.put("terminal solver/terminal scale", "GUI scale used while a terminal is open. Auto keeps your normal scale.");
        d.put("terminal solver/melody scale", "A separate GUI scale for Melody, which has a much wider board.");
        d.put("terminal solver/hide completion titles", "Hides the terminal completion title and subtitle on screen.");
        d.put("terminal solver/hide completion chat", "Hides the terminal completion lines in chat, including Terminal Timers' split times.");
        d.put("terminal solver/only hide others'", "Hides only the other players' completion lines and keeps your own.");
        d.put("terminal solver/logger chat lines", "One chat line per logged attempt: OPEN or NO OPEN, the delay, your eye height against the stand and block, pitch, distance and line of sight.");
        d.put("goldor frenzy/goldor frenzy timer", "Counts down to Goldor's next damage tick during Phase 3.");
        d.put("goldor frenzy/pre-goldor", "Also counts the gap between Storm dying and Goldor arriving.");
        d.put("goldor frenzy/show total", "Shows how long Phase 3 has been running instead of the countdown.");

        // Ability cooldowns + lag display
        d.put("performance hud/good color", "Color of a value that is doing well, with Color By Value on.");
        d.put("performance hud/okay color", "Color of a value that is fine but not great, with Color By Value on.");
        d.put("performance hud/bad color", "Color of a value that is poor, with Color By Value on.");
        d.put("performance hud/awful color", "Color of a value that is very bad, with Color By Value on.");
        d.put("performance hud/text color", "Color of every line when Color By Value is off, and of the CPS line.");
        d.put("tps", "Shows the server's ticks per second, capped at 20.");
        d.put("ping", "Shows your ping, colored: green under 100 ms, yellow under 150, orange under 200, red from 200.");
        d.put("fps", "Shows your current frames per second.");
        d.put("performance hud/frame time", "Shows the longest frame of the last 5 seconds and how many stutters there were"
                + " in the last minute. FPS is a count per second, so one long freeze barely moves it; this catches it.");
        d.put("performance hud/1% low fps", "Shows the FPS of your slowest 1% of frames over the last 5 seconds.");
        d.put("performance hud/stutter threshold", "A frame at least this long counts as a stutter. Left click for more,"
                + " right click for less.");
        d.put("performance hud/log stutters", "Writes each stutter, with what the frame was spent on and whether your PC"
                + " rather than the game held it up, to the log and to a stutter log file.");

        // P3 Status (2026-10-25)

        // P3 Nav

        // Hover Terminals + Run Summary
        d.put("click order", "Which correct slot Auto Terminals clicks next: First (top left to bottom right), Random, Closest to the last click or Furthest from it. Numbers keeps its fixed order; Stream Safe uses its own human order.");
        d.put("no first click delay in melody", "Cheat build only. Auto Terminals clicks the first Melody row as soon as the board is ready instead of waiting First Click Delay. Other terminals keep the delay, and the click timing after the first click is unchanged.");
        d.put("burst finish", "Cheat build only. Once the clicks left on a terminal are at most Burst Size, Auto Terminals sends all of them in one tick, as soon as the server has answered the clicks before. The clicks before it keep First Click Delay and the Min/Max Delay. Not used with Stream Safe.");
        d.put("burst size", "How many clicks may be left for Burst Finish to send them all in one tick, 1-5 (5 by default, the most Hypixel takes in 10 ticks).");
        d.put("auto terminals/mode", "Cheat build only. Normal: one click at a time, paced by the Min/Max Delay, with an optional Burst Finish. Burst: no single paced clicks; once a terminal is loaded every click goes out in bursts of up to Max Clicks Per Burst in one tick, each burst after the server answered enough of the last. Melody plays the same in both modes, and Stream Safe then applies to Melody only. Whole-terminal bursts are untested on Hypixel. Left click forward, right click back.");
        d.put("max clicks per burst", "Burst mode: the most clicks sent in one tick, 1-5 (5 by default, the most Hypixel takes in 10 ticks). Pane-order-free terminals take the rest in the next bursts; Click in Order waits for the server to answer a burst before the next.");
        d.put("delay between bursts", "Burst mode: the least time from one burst to the next, 0-500 ms (0 = the next tick). Still applied: First Click Delay before the first burst, one burst per tick, and waiting for the server to answer clicks that are in flight. The Min/Max Delay does not apply in Burst mode.");
        d.put("camera drift", "Cheat build only. While Auto Terminals clicks, the camera eases a little (4 degrees at most per terminal) toward where the last two clicks were heading. It rests while you walk, right click or something else is turning you. A normal game cannot turn with a menu open, so the server can see this.");
        d.put("queue terms", "Cheat build only. A click of yours on a correct terminal slot while the click before it is still waiting for the server is held and sent when the server answers, one per update. Auto Terminals clicking takes over when it is on.");
        d.put("terminal solver/terminal sounds", "Plays a sound for each correct click you make in a terminal and when you finish one. Needs the Terminal Solver on for the click sounds. Pick Default to play nothing for that part.");
        d.put("terminal solver/click sound", "The sound for each correct click. Left click forward, right click back; the new one plays once.");
        d.put("terminal solver/complete sound", "The sound when you finish a terminal (your own 'completed a terminal' line).");
        d.put("terminal solver/sound volume", "How loud the Terminal Sounds are.");
        d.put("terminal solver/terminal click path", "After a terminal closes, shows your clicks as numbered dots joined by lines for 4 seconds: green for a right slot, red for a wrong one. Needs the Terminal Solver on.");
        d.put("hover terminals", "Cheat build only. Resting the mouse on a correct terminal slot clicks it for you.");
        d.put("hover delay", "Cheat build only. The least time between two hover clicks, 0-300 ms. A correct slot under the mouse clicks at once when that long has passed since the last one.");
        d.put("hover jitter", "Cheat build only. Adds a random extra delay to each hover click.");
        d.put("hover melody", "Cheat build only. Rest the mouse on a Melody row button and it clicks once when the moving pane reaches the right column.");
        d.put("hold to click", "Hold left click in a terminal and the slot under the mouse is clicked again and again, like holding the drop key, but only when it is a correct click.");
        d.put("hold first delay", "How long left click is held before the repeat starts, 0-1000 ms.");
        d.put("hold repeat", "Time between repeat clicks while left click stays held, 50-500 ms.");
        d.put("don't repeat split timers", "Leaves the per-phase lines out of the summary when Split Timers already announces them.");
        d.put("announce personal bests", "Tells you in your own chat when a run beats your best time or score for that floor.");
        d.put("pb minimum score", "A run only counts as a personal best if you finished it (boss defeated) with at least this Hypixel Team Score: S (270) or S+ (300). Wiped, abandoned or lower-scored runs never set or announce a best.");
        d.put("record device/terminal times", "Also saves when each device or terminal was completed, shown in a run's View page.");
        d.put("runs kept", "How many finished runs to keep, 5-500; the oldest are dropped first.");
        d.put("open last run", "Opens the full summary of the most recent finished run.");
        d.put("clear history", "Deletes every saved run and personal best immediately, with no confirmation.");

        // Teammate highlight + clear splits + core entry
        d.put("unknown class color", "Color used for a teammate whose class isn't known yet.");
        d.put("show name", "Draws the teammate's name above their box.");
        d.put("show distance", "Shows how many blocks away each teammate is.");
        d.put("highlight self", "Also boxes your own player model (third person / freelook).");
        d.put("skip dead", "Skips teammates the tab list currently shows as DEAD.");
        d.put("clear splits", "Splits the clear phase into Blood Rush, Blood Open, Watcher Dialogue and Blood Clear.");
        d.put("watcher move", "Adds a row for how long after the blood door opens the Watcher starts moving.");
        d.put("300 score split", "Prints one chat line, only to you, the moment the run's score first reaches 300: the time from the run start with lag and without lag.");
        d.put("300 score on hud", "Adds a 300 Score row to the Split Timers HUD: counts up until the score first reaches 300, then stays at that time.");
        d.put("core entry times", "Times how long each player takes to step inside the core after \"The Core entrance is opening!\".");
        d.put("only slowest", "Core Entry Times shows only the slowest player into the core (the Split Timers list and the run summary in chat) instead of everyone. Slowest To Chat and Slowest To Party already send only the slowest.");
        d.put("slowest to chat", "Prints the slowest player into the core in your own chat once per run.");
        d.put("slowest to party", "Sends the slowest core entry line to party chat once per run.");
        d.put("ability cooldowns/display", "How the cooldown list is drawn and how many lines it may use.");
        d.put("ability cooldowns/detection", "How the mod notices you used an ability: its sound, the action bar message, or both.");
        d.put("ability cooldowns/abilities", "Tick the abilities you want timed; the number is each one's cooldown in seconds.");
        d.put("adaptive ice fill", "Cheat build: each hop waits for the server to take the tile you are on, so lag cannot break a section. Off: hops go at the pace of Ice Fill Delay.");
        d.put("ice fill delay", "Cheat build: one hop every this many ticks, 1 = every tick. Waits for no landing or tile, so lag can break a section; it then starts that section again.");
        d.put("auto puzzles", "Cheat build only. Solves dungeon puzzle rooms for you, with each puzzle's solver on or off.");
        d.put("puzzle times", "Adds the time each puzzle took (or has taken so far) to its row.");
        d.put("solver names", "Adds the name of the player who solved or failed each puzzle to its row.");
        d.put("invite delay", "Seconds between disbanding the party and inviting everyone back, 0 to 10 in half seconds.");
        d.put("auto rejoin", "Accepts the invite when another player disbands the party and invites you back within the Rejoin Window.");
        d.put("rejoin after kick", "Accepts the invite when you are kicked from a party, or leave it with !reinv, and the leader or a member of that party invites you back within the Rejoin Window.");
        d.put("rejoin window", "How many seconds after the disband or kick an invite from a former member is accepted.");
        d.put("carry tracker", "Tracks the players you carry: runs done on their floor, payments due, and each run's score, time and deaths. Open the menu with /carry. Alerts you only; nothing is sent to them.");
        d.put("carry tracker/open carry menu", "Opens the same menu as /carry: add, edit and remove carries and see each player's runs and coins.");
        d.put("carry tracker/show on hud", "Lists your carries on screen while you are on SkyBlock: name, floor, runs done and any coins due. Move it in the HUD editor.");
        d.put("carry tracker/finished alert", "One title, sound and chat line that only you see when a carry's last run is done, with the coins they still owe.");
        d.put("carry tracker/remove when done", "Removes a carry once its runs are done and nothing is left to collect. Off by default.");
        d.put("watcher speed title", "Shows Vroom, Watcher, Yawn or Zzz when the Watcher finishes speaking (under 14.5, 15.5 and 16.5 seconds).");
        d.put("watcher breakdown", "Prints one chat line with the speak, move, kill and total time when the blood room ends.");
        d.put("send to party chat", "Once per run, when the Watcher is done, sends the speak time to party chat with /pc (only while others are in your dungeon party).");
        d.put("blessings hud", "Draws one line per blessing you have picked up while inside a dungeon.");
        d.put("roman numerals", "Writes blessing levels as V instead of 5.");
        d.put("shown blessings", "Which blessings may appear on the HUD.");
        d.put("cheat utils", "Cheat build only. Secret Aura, which auto-interacts with dungeon secrets, plus the shared click pacing for cheat automations.");
        d.put("croesus", "Shows what each dungeon reward chest is worth and logs your claims. Auto Croesus is its own tab (cheat build).");
        d.put("auto croesus/min delay", "Cheat build only. Shortest random wait between Auto Croesus's clicks, 100-2000 ms.");
        d.put("auto croesus/max delay", "Cheat build only. Longest random wait between Auto Croesus's clicks, 100-2000 ms.");
        d.put("display options", "Borderless fullscreen, keeping the mouse in menus, Fullbright, the pause menu's icons and the Swap Accounts colors.");
        d.put("pack disabler/paper menu buttons", "Minecraft 26.3 redrew maps as folded maps. With Pack Disabler on, Hypixel's map buttons (Create Sell Offer, Create Buy Order) are drawn as paper again, close to the old flat sheet. 26.2 already draws the old sheet, so it changes nothing there. On by default.");
        d.put("24h skyblock time", "Shows the SkyBlock clock as 13:40 instead of 1:40pm.");
        d.put("auto routes/color", "The color every Auto Routes node marker uses while Uniform Color is ON.");
        // Categories and folders added 2026-10-07 when the New category was removed.
        // Re-keyed from "new/..." (scoped by the old New category, which no longer exists) to the sub-tab that shows
        // them; every other "new/..." entry was shadowed by a sub-tab or plain key and is gone. Testkit 412 compares
        // every former New row's tooltip with what it showed there.
        d.put("social", "Friends, best friends and the profile viewer.");
        d.put("cosmetics", "Client-side looks: supporter names and sizes, the Name Changer, Custom Items, the Nickhider, the Ribbon Trail and the Trail.");
        d.put("items", "Inventory, storage, item, pet, auction house and bazaar features.");
        d.put("chat", "Chat options: translation, typo fixing, emotes, copying messages, voice to text, Spotify and the /cringe and meow replies.");
        d.put("auto door opener/mode", "Cheat build only. Triggerbot clicks locked doors you aim at; Aura clicks the nearest locked door in range.");
        d.put("auto door opener/range", "Cheat build only. How close a locked door must be before Aura clicks it, 2.0-4.5 blocks from your eyes to the edge of the door.");
        d.put("auto door opener/swing hand", "Cheat build only. Swings your arm each time a door is clicked.");
        d.put("secrets/score/timing/trigger", "The in-game event that sends the message on this row.");
        d.put("etherwarp waypoints/x", "Removes this one waypoint from this run's list.");
        // Re-keyed when the automation moved into its own section on 2026-09-30. A tooltip key is scoped by
        // the SUB-TAB that built the widget, so a widget that moves to another sub-tab silently loses its
        // tooltip - describe() falls back rather than erroring, so nothing complains.
        //
        // "experiments/mode" is gone with the Mode button: the solver and the automation are two independent
        // settings now, not two positions of one switch.
        d.put("fast/auto leap/fast leap", "Left-clicking a leap item in a dungeon leaps straight to your target instead of opening the menu (cheat build only).");
        d.put("fast/auto leap/leaps", "One row per leap spot: Off (unused), Fast (your left click with a leap item there leaps) or Auto (it leaps by itself on its trigger). Who each one leaps to is on the Universal and Set Class Targets pages.");
        String[][] leapTriggers = {{"door opener", "whoever last opened a Wither or Blood door. Auto leaps as soon as one opens"},
                {"crystal", "the Crystal target in F7 P1. Auto leaps the moment you pick up an Energy Crystal"},
                {"predev", "the Predev target in F7 P1/P2. Auto leaps on Storm's 'happy to show you' line"},
                {"green pad", "the Green Pad target in F7 P2. Auto leaps on Storm's 1st crush"},
                {"yellow pad", "the Yellow Pad target in F7 P2. Auto leaps on Storm's 2nd crush"},
                {"purple pad", "the Purple Pad target in F7 P2. Auto leaps on Storm's 1st crush"},
                {"py healer", "the PY Healer target in F7 P2. Auto leaps when a teammate reaches the spot"},
                {"storm death", "the Storm Death target in F7 P2. Auto leaps when Storm dies"},
                {"middle", "the Middle target in F7 P4 outside the middle. Auto leaps on Necron's 'impressive trick' line"},
                {"p4", "the P4 target in the middle. Auto leaps on Necron's 2nd 'ARGH!'"},
                {"relic", "the Relic target in P5. Auto leaps as soon as you pick up a relic"}};
        for (String[] t : leapTriggers) {
            d.put("fast/auto leap/" + t[0] + " leap", "Fast/Auto column: goes to " + t[1] + ". Off: unused (its target and mode are kept, dimmed). Fast: your left click with a Spirit Leap or Infinileap there leaps. Auto: it leaps by itself. On Set Class Targets it is that class's own value (Same = the Universal one; used while Targets is Set Class). Left click forward, right click back (cheat build only).");
        }
        // The 2026-11-02 layout: front page, then the Universal Targets and Set Class Targets pages.
        d.put("fast/auto leap/targets", "Which targets the leaps use: Universal (the Universal Targets page, whatever class you play) or Set Class (the Set Class Targets page's pick for the class you are playing; a leap with none set there uses its Universal target). Left click forward, right click back (cheat build only).");
        String universal = "Opens the Universal Targets page: who each leap goes to, whatever class you play.";
        d.put("fast/auto leap/universal targets >", universal + " Lit when Targets is Universal.");
        d.put("fast/auto leap/universal targets (in use) >", universal + " The leaps use this page now (Targets: Universal).");
        String setClass = "Opens the Set Class Targets page: who each leap goes to while you play the class you pick there.";
        d.put("fast/auto leap/set class targets >", setClass + " Lit when Targets is Set Class.");
        d.put("fast/auto leap/set class targets (in use) >", setClass + " The leaps use this page now (Targets: Set Class).");
        d.put("fast/auto leap/< back", "Back to the Fast/Auto Leap front page.");
        d.put("fast/auto leap/when you play", "The class whose targets this page shows and edits. Your class is read off the dungeon tab list, with a Leap Order class pick on your own name applied. Left click forward, right click back.");
        d.put("fast/auto leap/door opener", "Door Opener has no target to set: it leaps to whoever last opened a Wither or Blood door.");
        String pick = " On Universal Targets: a class (the teammate who has it, Leap Order's class picks included), a party member by name, or None. On Set Class Targets the same for the class picked above, or Same as Universal. Left click forward, right click back.";
        String[][] spots = {{"crystal", "the Crystal leap (P1)"}, {"predev", "the Predev leap"}, {"green pad", "the Green Pad leap"},
                {"yellow pad", "the Yellow Pad leap"}, {"purple pad", "the Purple Pad leap"}, {"py healer", "the PY Healer leap"},
                {"storm death", "the Storm Death leap"}, {"middle", "the Middle leap (P4)"}, {"p4", "the P4 leap"},
                {"relic", "the Relic leap (P5)"}};
        for (String[] s : spots) {
            d.put("fast/auto leap/" + s[0], "Who " + s[1] + " goes to." + pick);
            leapCells(d, s[0], s[1]);
        }
        leapCells(d, "i3 leap", "the I3 Leap (standing anywhere in section 3 while section 1 is active (P3 started, S1 not finished): a Fast Leap click goes there, and on Auto it leaps there when you complete the section 3 device; None = the S3 to S4 pick is used)");
        leapCells(d, "i4 leap", "the I4 Leap (standing at the Simon Says device while section 1 or 2 is active (P3 started, that section not finished): a Fast Leap click goes there, and on Auto it leaps there when you complete the Simon Says device; None = the S1 to S2 pick is used)");
        String[] p3 = {"s1 to s2", "s2 to s3", "s3 to s4", "s4 to core"};
        String[] p3Spots = {"i3 leap", "i4 leap", "s1 to s2", "s2 to s3", "s3 to s4", "s4 to core"};
        for (String r : p3Spots) {
            d.put("fast/auto leap/" + r + (r.endsWith("leap") ? "" : " leap"), "Fast/Auto column: this P3 leap alone. Off: it never leaps, whatever the other P3 rows do (its target and mode are kept, dimmed). Fast: your left click with a Spirit Leap or Infinileap in this P3 spot leaps. Auto: it leaps by itself when the section (for I3 Leap, your section 3 device) completes. I3 Leap Off means no leap at all in section 3 before section 1 is finished, even for the S3 to S4 pick; I4 Leap Off means no leap at the Simon Says device in section 1 or 2. On Set Class Targets it is that class's own value (Same = the Universal one; used while Targets is Set Class). Left click forward, right click back (cheat build only).");
        }
        for (int sec = 0; sec < 4; sec++) {
            leapCells(d, p3[sec], "the P3 leap while you stand in section " + (sec + 1));
        }
        d.put("fast/auto leap/click delay", "Minimum time between fast leap clicks, 100-500 ms (cheat build only).");
        d.put("fast/auto leap/leap timeout", "How long a leap waits for the Spirit Leap menu, then for the target's head, before it gives up and gives you your inputs back, 0.5-5 s in 0.25 s steps, 2 s by default (cheat build only).");
        d.put("leap timeout", "How long a leap waits for the menu, then for the target's head, before giving up, 0.5-5 s (cheat build only).");
        d.put("fast/auto leap/block inputs", "Blocks your keyboard and mouse while a fast or auto leap is clicking (cheat build only).");
        d.put("no rotate", "Leaping takes your target's look direction, as Hypixel does for other leaps. Only your own leaps.");
        d.put("fast/auto leap/fast mode", "Blocks input only between the leap menu opening and the click (cheat build only).");
        d.put("fast/auto leap/return to", "The hotbar slot an Auto leap swaps to after leaping, when it had to swap to the leap: your previous slot, Stay on Leap (no swap back), or a fixed slot 1-9 (cheat build only).");
        d.put("fast/auto leap/keywords", "Posmsg mode: party-chat words that mark who is at this spot, comma separated.");
        for (int sec = 1; sec <= 4; sec++) {
            d.put("fast/auto leap/s" + sec, "Who you leap to in P3 when a section is done while you stand in section " + sec + "." + pick);
            d.put("fast/auto leap/s" + sec + " keywords", "Posmsg mode: party-chat words that mark who is at section " + sec + ", comma separated.");
        }
        d.put("sharp shooter (i4)/i4 solved popup", "Shows a title on screen when the i4 device is completed.");
        d.put("sharp shooter (i4)/bers only", "Shows the I4 Solved popup only when you play the Berserker class.");
        d.put("sharp shooter (i4)/solver", "Highlights the i4 blocks you have hit, in Hit Color.");
        d.put("auto i4/mode", "Rotate turns your camera to each target before shooting; No Rotate only sends the aim with the shot (cheat build only).");
        d.put("auto i4/weapon", "Which bow Auto i4 uses: Terminator or Machine Gun Shortbow (cheat build only).");
        d.put("auto i4/terror aim", "While you wear Terror Armor (2+ pieces) at 10 Hydra Strike stacks, your Terminator or Machine Gun Shortbow fires 2 extra arrows: Auto i4 then aims the wider spread to cover the most targets still needed, never missing the lit one. Detected by itself; without Terror or stacks it aims as usual (cheat build only).");
        d.put("auto i4/prefire lead", "How long before P3 starts (Goldor's first line, about 1 s after Storm dies; it never starts before Storm dies) the Terminator starts prefiring the device, 0-3000 ms (cheat build only).");
        d.put("auto i4/rotation time", "How long the camera takes to turn to each target, 0-400 ms (cheat build only).");
        d.put("auto i4/predictions", "Also fires at the likely next target so the arrow is already in flight (cheat build only).");
        d.put("auto i4/delay", "Auto i4 time between shots, a fresh value between the two ends each session, 67-1000 ms (cheat build only).");
        d.put("auto i4/aim shake", "How much the aim moves like a hand: a varied spot inside each target and, in Rotate, turns of varied speed that swing past and settle and a small sway between shots; every shot still lands on its target. 0% is the exact, still aim (cheat build only).");
        d.put("auto i4/auto stun goldor", "Berserk at i4: draws a Last Breath from the i4 plate and releases it so the arrow reaches Goldor as he spawns at the start of P3, timed from Storm's death line and your ping, then swaps back to your bow. Needs a Last Breath in the hotbar; Auto i4 waits while it shoots, and chat says why when it cannot shoot. Practice it in the sim with F7 Boss > P2 Storm > Death (i4) (cheat build only).");
        d.put("auto i4/stun release offset", "Moves the Auto Stun Goldor release earlier (minus) or later (plus), in ticks, if the arrow arrives before or after Goldor on your connection. 0 is the computed tick.");
        d.put("auto i4/shot accuracy", "Chance that each Auto i4 shot is aimed correctly, 0-100% (cheat build only).");
        d.put("auto i4/order", "Which mask Auto Mask tries after Phoenix.");
        d.put("auto i4/auto", "Leaps to the i4 target as soon as the device is completed (cheat build only).");
        d.put("auto i4/fast leap", "At the i4 spot, left-clicking a leap item leaps straight to the i4 target (cheat build only).");
        d.put("auto i4/target", "Who the i4 leap goes to: a class, a typed player, or Melody.");
        d.put("auto i4/class", "Class the i4 leap goes to. Left click cycles forward, right click back.");
        d.put("auto i4/player", "Type the name of the player the i4 leap goes to.");
        d.put("auto i4/backup", "Who to leap to if no Melody player is known yet. Left click cycles forward, right click back.");
        d.put("mapping", "Dungeon-map research tools that dump the raw pixels of the map you are holding.");
        d.put("object hider/object hider", "Object Hider as a whole - off, nothing here hides anything (Hide Fire Overlay included), whatever the switches below say.");
        d.put("player stats", "HUD line with your health, mana and defense, read off the action bar.");
        d.put("open how lucky are you", "Opens the How Lucky Are You screen (also /luck and /profit luck). Dungeon chest odds use each run's own score: 300 or more is S+ and gets the S+ bonus, anything lower the base odds (S and A are the same). Your Treasure accessory and Boss Luck raise the odds by themselves; the Box shard is not counted. A run with no known score is left out and the screen says how many. Chests you see in Croesus count from this version on.");
        d.put("drop chat line", "After a tracked drop, prints how many you got against how many the odds expected.");
        d.put("share my luck", "Sends your overall luck and top drops to mod users in your relay room. Needs Show Me As A Mod User on.");
        d.put("leap order class", "Cycles this player's class override (None, Mage, Tank, Healer, Archer, Berserker). Right click goes back.");
        d.put("secret aura/boss lever range", "How close a boss lever must be to be flicked, in blocks from your eyes to the edge of the lever.");
        d.put("secret aura/boss lever swing hand", "Plays your arm swing each time a boss lever is flicked here (cheat build only).");
        d.put("fairy souls/chat feedback", "Prints a chat line when a route starts, finishes or is canceled.");
        d.put("fairy souls/text scale", "Size of the destination label drawn above the target, 0.5x to 3x.");
        d.put("sure? reset island", "Click once more to clear this island's found-soul log for this profile.");
        d.put("sure? reset every island", "Click once more to clear the found-soul log for every island on this profile.");
        d.put("m7 wither king line lead", "How early this prompt fires, in milliseconds, before the moment it aims at.");
        d.put("m7 dragon spawns lead", "How many milliseconds before a dragon spawns to prompt.");
        d.put("m7 necron drop-down lead", "How many milliseconds before Necron lands, about 8 seconds after his first line, to prompt. 3000 by default.");
        d.put("m7 storm (p2) lead", "How many milliseconds before Storm's fight starts, about 5 seconds after his first line, to prompt. 3000 by default.");
        d.put("f5/m5 livid lead", "How early to prompt, in milliseconds, before Livid's opening invulnerability ends.");
        d.put("refreshing...", "A price refresh is already running and can take a while.");
        d.put("secret aura/delay", "Cheat build: how long (0-1000 ms) you must aim at a secret before it is clicked.");
        d.put("secret aura/cooldown", "Cheat build: minimum time (0-1000 ms) between Secret Triggerbot clicks.");
        d.put("secret aura/swap to slot", "Cheat build: switches to the hotbar slot below before clicking a secret.");
        d.put("secret aura/swap slot", "Cheat build: hotbar slot (1-9) to switch to before clicking a secret.");
        d.put("secret aura/trigger chests", "Cheat build: lets Secret Triggerbot click chests and trapped chests.");
        d.put("left click opens secrets/chests", "Cheat build: a left click opens chests and trapped chests.");
        d.put("secret aura/trigger wither essence", "Cheat build: lets Secret Triggerbot click Wither Essence skulls.");
        d.put("left click opens secrets/wither essence", "Cheat build: a left click opens Wither Essence skulls.");
        d.put("secret aura/trigger redstone key", "Cheat build: lets Secret Triggerbot click Redstone Key skulls.");
        d.put("left click opens secrets/redstone key", "Cheat build: a left click opens Redstone Key skulls.");
        d.put("secret aura/trigger levers in rooms", "Cheat build: lets Secret Triggerbot click levers in dungeon rooms.");
        d.put("left click opens secrets/levers in rooms", "Cheat build: a left click opens levers in dungeon rooms.");
        d.put("secret aura/trigger levers in boss", "Cheat build: lets Secret Triggerbot flip the F7/M7 P3 levers in the boss. Off: it does nothing in boss.");
        d.put("left click opens secrets/levers in boss", "Cheat build: a left click on a lever in the boss flips it. Off: it mines as usual.");
        d.put("secret aura/swap back", "Cheat build: switches back to your previous hotbar slot after the click.");
        d.put("secret waypoints/style", "Fill draws a solid box, Outline only its edges, Fill + Outline both.");
        d.put("full block/levers", "Cheat build: makes levers easier to click by enlarging their hitbox.");
        d.put("full block/buttons", "Cheat build: makes buttons easier to click by enlarging their hitbox.");
        d.put("full block/chests", "Cheat build: makes chests and trapped chests easier to click by enlarging their hitbox.");
        d.put("full block/wither essence", "Cheat build: makes Wither Essence skulls easier to click by enlarging their hitbox.");
        d.put("full block/expands interaction hitboxes for easier clicking.", "Cheat build: enlarges the hitbox of chosen blocks so they are easier to click.");
        d.put("video browser/overlay", "Shows or hides the Shorts window without closing the browser.");
        d.put("video browser/position", "Which corner or side of the Minecraft window the Shorts window sits in.");
        d.put("video browser/size", "Height of the Shorts window as a percent of the Minecraft window (20-100%).");
        d.put("video browser/margin", "Gap in pixels (0-200) between the Shorts window and the window edges.");
        d.put("video browser/opacity", "How see-through the Shorts window is, 20% (faint) to 100% (solid).");
        d.put("video browser/volume", "Shorts video volume, 0-100%.");
        d.put("video browser/theme", "Color scheme for the Shorts window: System, Dark, Light or Amber.");
        d.put("video browser/next", "Keybind that skips to the next Short.");
        d.put("video browser/previous", "Keybind that goes back to the previous Short.");
        d.put("video browser/mute", "Keybind that mutes or unmutes the Shorts video.");
        d.put("video browser/reset to default size", "Puts the Size slider back to its default.");
        d.put("terminal solver/numbers", "Highlights the next two panes to click in the 'Click in order!' terminal.");
        d.put("terminal triggerbot/delay", "Cheat build: how long your crosshair must stay on a terminal before it opens, 0-1000 ms.");
        d.put("terminal triggerbot/cooldown", "Cheat build: minimum time between two terminal opens, 0-2000 ms.");
        d.put("terminal triggerbot/range", "Cheat build: how far away you can open a terminal you look at, 1-3 blocks.");
        d.put("relic triggerbot", "Cheat build: in M7 P5, clicks the relic or its own cauldron when your crosshair is already on it.");
        d.put("relic look", "Cheat build: in M7 P5, turns you to a nearby relic, then to its cauldron once you hold it.");
        d.put("dungeon/termism", "Opens fake F7/M7 terminals to practice on anywhere; /termism opens it too.");
        d.put("chat/translate", "Run /translate to change the language, or pick it below; all your messages are then sent in that language.");
        d.put("window layout/monitor", "Which monitor the picker tiles onto; Auto uses the monitor this window is on.");
        d.put("window layout/gap", "Empty space in pixels (0-20) around the edges and between window slots.");
        d.put("room name below map", "Shows the name of the room you are standing in under the HUD map.");
        d.put("color rooms by type", "Paints each room its real color by type; off uses the Normal color for every room.");
        d.put("custom checkmark sprite", "Off: the map's checks, crosses and question marks are Hypixel's own, copied off your hotbar map. On: the mod's outlined marks, or your own pictures.");
        d.put("open sprite folder", "Opens the folder for your own marks: put green.png, cleared.png, failed.png and unopened.png in it (small pixel art, up to 64x64). A missing one uses the mod's mark.");
        d.put("darken unexplored", "How much darker unopened rooms are drawn, 0 to 0.9 (0 by default). On Funny Map (cheat build), every room your hotbar map has not opened yet; at 0 Funny Map draws them in their own color, the same before and after the run starts.");
        d.put("edit scheme", "Opens this scheme on a sample map: rename it, change each room and door color, reset it or delete it.");
        d.put("new custom scheme", "Makes a new Custom scheme from the colors on the map now, switches to it and opens it to edit. Every scheme is saved.");
        d.put("map background", "Color behind the map; the alpha slider sets how see-through it is.");
        d.put("current room", "Highlight color over the room you are standing in; alpha 0 turns it off.");
        d.put("sure? reset best time", "Click once more to wipe your best crystal placement time for good.");
        d.put("secret waypoints/precise outline", "ON traces the exact shape of chests, levers and essence skulls; OFF draws a plain box.");
        d.put("breaker aura/precise outline", "ON traces each picked block's own shape; OFF draws a full box.");
        d.put("ender nodes/reset colors to default", "Puts the box and path colors back to the normal ones.");
        d.put("beacon ready alert/reset color to default", "Puts the color back to the normal one.");
        d.put("secret waypoints/through walls", "Draws the waypoints through walls.");
        d.put("secret waypoints/chest color", "Color of the chest waypoints.");
        d.put("secret waypoints/item color", "Color of the item waypoints.");
        d.put("secret waypoints/show crypts", "Also boxes each crypt tomb in your room, found from its slab lid. It goes as soon as you blow it open.");
        d.put("secret waypoints/show princes", "Also boxes the prince's golden crypt when your room has one. It goes as soon as you blow it open.");
        d.put("secret waypoints/crypt color", "Color of the crypt waypoints.");
        d.put("secret waypoints/hide crypts after 5", "Stops showing crypt waypoints once the tab list counts 5 crypts, the most the score uses.");
        d.put("secret waypoints/hide princes after 1", "Stops showing prince waypoints once a prince has fallen this run; the bonus comes only once.");
        d.put("secret waypoints/prince color", "Color of the prince waypoints.");
        d.put("solver highlight", "Whether this solver draws its boxes, waypoints and lines in the world. Off, it still solves (and its chat and HUD lines stay); only the world drawing stops.");
        d.put("solver highlight through walls", "Draws this solver's highlights through blocks so you can see answers early.");
        d.put("solver precise outline", "ON traces the exact shape of each block this solver highlights, such as a chest or a lever; OFF draws a plain box.");
        d.put("solver highlight style", "Draws this solver's waypoints as an outline, a see-through fill, or both.");
        d.put("solver highlight line width", "Thickness of this solver's outlines and lines. Left alone, each box and line keeps the width it always had.");
        d.put("solver highlight color", "The color of this solver's highlight.");
        d.put("solver answer color", "The color of the correct answer's box.");
        d.put("solver correct chest color", "The color of the box on the right answer.");
        d.put("solver wrong chest color", "The color of the boxes on the wrong answers (when they are shown).");
        d.put("solver path color", "The color of the path line.");
        d.put("solver next box color", "The color of the box on the next block to step to.");
        d.put("solver ready lever color", "The color of the lever box when its water time has arrived.");
        d.put("solver waiting lever color", "The color of the lever box while you still have to wait.");
        d.put("solver lever line color", "The color of the line from the first lever to the second.");
        d.put("solver first blaze color", "The color of the blaze to kill first.");
        d.put("solver second blaze color", "The color of the blaze to kill second.");
        d.put("solver third blaze color", "The color of the blaze to kill third.");
        d.put("solver other blazes color", "The color of every blaze after the third.");
        d.put("solver best move color", "The color of the cell to play.");
        d.put("solver predicted move color", "Color of the square Show Prediction outlines on the computer's turn.");
        d.put("solver misaligned pair color", "The color of a pair of beam blocks that is not lined up yet. Aligned pairs keep their own different colors.");
        d.put("chest esp color", "The color of the box drawn on a chest your search found. Unset, it follows the menu theme.");
        d.put("pattern color a", "The first color of the Stripes, Gradient and Center Band cape patterns.");
        d.put("pattern color b", "The second color of the Stripes, Gradient and Center Band cape patterns.");
        d.put("waypoint show distance", "How far away a saved Etherwarp waypoint still shows its box.");
        d.put("waypoint box line width", "Thickness of the outline on Etherwarp waypoint boxes.");
        d.put("waypoint line width", "Thickness of the outline on Secret Waypoint boxes.");
        d.put("door line width", "Thickness of the outline on Wither and Blood door boxes.");
        d.put("arc color", "The color of the predicted arc and its landing box. Follows the menu theme until you pick one.");
        d.put("thrown items", "Also shows the predicted flight of a held Snowball or Egg.");
        d.put("ice spray", "Auto Livid swaps to the Ice Spray Wand in your hotbar and casts it at the real Livid each time its cooldown is over (5 seconds, less as a Mage), when he is within 7 blocks and under your look, then swaps back to your weapon.");
        d.put("kill only as mage", "Auto Livid only does the hitting while you are playing Mage. The walk, swaps, Ragnarock and aim run on any class.");
        d.put("livid color", "Livid Solver: Match Livid draws the highlight and the tracer in the Livid's own wool color. Custom uses the Highlight Color you set below for both.");
        d.put("tracer color", "Livid Solver, Custom color mode: the color of the line from you to Livid.");
        d.put("tracer thickness", "How thick the line from you to Livid is drawn, in units from 1 to 10.");
        d.put("party interop/party interop", "Shares and receives dungeon run info with your party; turn off to stop both.");
        d.put("party interop/work it out myself", "Works out dungeon run info on its own from what Hypixel already sends you.");
        d.put("party interop/read party chat", "Reads the announcements other dungeon mods make in party chat.");
        d.put("party interop/use mod relay", "Accepts dungeon info from party members running this mod, including the secret count each one shares for Run Stats.");
        d.put("party interop/local mod bridge", "Reads dungeon info from NoammAddons and Odin if you have them installed.");
        d.put("superboom color", "Marker color for Superboom nodes.");
        d.put("auto routes/path color", "Marker color for Path nodes.");
        d.put("auto routes/align color", "Marker color for Align nodes.");
        d.put("auto routes/bat color", "Marker color for Bat nodes.");
        d.put("auto routes/crypt color", "Marker color for Crypt nodes.");
        d.put("auto routes/jump color", "Marker color for Jump nodes.");
        d.put("auto routes/add align node key", "Keybind that opens chat with /ar add align: type the box size (w<n> l<n>) and press Enter.");
        d.put("auto routes/start on predicted landing", "Starts the route while the last warp of your trip to the start node is still in the air, 2 to 3 ticks sooner. Off waits for the landing.");
        d.put("auto routes/thickness", "Line thickness of the Auto Routes node markers and path line, 1 to 8.");
        d.put("auto routes/active node color", "Color of the node the route is currently walking to or performing.");
        d.put("auto routes/keybinds", "Binds a key to each /ar command (cheat build only).");
        d.put("auto routes/recording", "Records a route: stand on the start block, press Start, run the room, press Stop (cheat build only).");
        d.put("auto routes/show node numbers", "Shows each node's number over it, as used by /ar delete <n> and /ar remove <n>.");
        d.put("auto croesus/auto croesus", "Claims the profitable chests of every unclaimed run from the Croesus menu. Turn it on here, then press Start Croesus over the menu (cheat build only).");
        d.put("custom mage beam/fade", "Fades the custom Mage beam out instead of vanishing all at once.");
        d.put("custom mage beam/hide beam", "Hides the mage beam completely, with no custom beam either; works even with Custom Mage Beam off.");
        d.put("custom mage beam/width", "How thick the custom Mage beam is drawn.");
        d.put("custom mage beam/duration", "How long each custom Mage beam stays drawn, 5-100 ticks.");
        d.put("custom mage beam/shape", "How the custom Mage beam is drawn: Square, Flat or Cylinder.");
        d.put("custom mage beam/color mode", "Solid: the Beam Color. Fade: from the Beam Color at the start to the Fade Color at the end. Rotating: a rainbow along the beam that turns over time.");
        d.put("custom mage beam/fade color", "The color the beam fades to at its far end in the Fade color mode.");
        d.put("auto dialogue/delay", "How long Auto Dialogue waits before clicking the option, 0-40 ticks (cheat build only).");
        d.put("breaker aura/reach", "How far a picked block can be and still be broken, in blocks from your eyes to the edge of the block, 1.0 up to the measured limit (cheat build only).");
        d.put("breaker aura/zero ping", "Broken blocks vanish on your screen instantly instead of waiting for the server (cheat build only).");
        d.put("breaker aura/cooldown", "How long Breaker Aura waits between breaks, 0-20 ticks (cheat build only).");
        d.put("breaker aura/auto swap", "Lets Breaker Aura switch to your Dungeon Breaker by itself (cheat build only).");
        d.put("breaker aura/display", "Highlight draws your picked blocks normally; Waypoint draws them through walls anywhere within your render distance (cheat build only).");
        d.put("breaker aura/box style", "Draws picked blocks as outlines, filled boxes, or filled boxes with an outline (cheat build only).");
        d.put("breaker aura/pause in edit mode", "Stops Breaker Aura swinging while Auto Routes edit mode is active (cheat build only).");
        d.put("breaker aura/swap delay", "Ticks to wait after swapping to the Dungeon Breaker before swinging (cheat build only).");
        d.put("breaker aura/swap back after", "Idle ticks before your hotbar swaps back to your previous item (cheat build only).");
        d.put("breaker aura/choose breaker aura config", "Picks which picked-blocks config is active, or creates and deletes configs (cheat build only).");
        d.put("breaker aura/open breaker aura folder", "Opens the folder holding your Breaker Aura configs so you can share them.");
        d.put("breaker aura/reload breaker aura picks", "Re-reads the active config from disk. Same as /breakeraura reload.");
        d.put("blood camp/show overlay", "Draws the predicted landing box and countdown over each blood mob.");
        d.put("blood camp/kill popup", "Shows a KILL popup just before the Watcher's final move.");
        d.put("blood camp/kill popup lead", "Ticks before the predicted move that the popup switches to KILL, 0-20.");
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            // Cheat-only tabs (2026-10-07): Blood Camp's automation in its own Auto Blood Camp tab, and Auto Close
            // Chest. Inside the constant, so a legit jar carries none of these strings.
            d.put("auto blood camp/trigger bot", "Cheat build: clicks a blood mob on its kill timer when you aim at it, never faster than your attack speed. Works with Blood Camp on or off.");
            d.put("auto blood camp/aura", "Cheat build, Blood Room only: turns you to the next blood mob you can see and clicks it at your weapon's attack speed until it dies; moving your mouse takes over. Turning the Aura on turns the Trigger Bot off (and the other way round).");
            d.put("auto blood camp/never miss", "No mob timer: once the Kill Popup's KILL is up, attacks a blood mob the tick after it spawns, once it is under your look and in sight, and keeps hitting one that survives. Overrides Trigger Offset (hidden while on).");
            d.put("auto blood camp/auto detect lag", "Times the click from the kill timer, which allows for your measured ping. Off: from the countdown's own end.");
            d.put("auto blood camp/trigger offset", "Ticks from the kill timer (box turns green) to the click, -10 to 10: left (below 0) clicks early, right (above 0) late. +1 by default. Not used (and hidden) while Never Miss is on.");
            d.put("auto blood camp/mage only", "The Trigger Bot and the Aura act only while the dungeon tab list says you are the Mage.");
            d.put("auto blood camp/work just outside blood room", "The Trigger Bot and the Aura also work while you stand up to 6 blocks outside the Blood Room's walls (reach and line of sight still apply). Off: only inside the room.");
            d.put("auto blood camp/wall corner", "Move Around only, off by default. Before the kill timer you wait tucked into a wall corner of the Blood room, out of the mobs' way, and walk out when a mob can be killed within the walk plus a short margin, then go back. After the kill timer the corner is only used if it is close enough to walk out of in time for the next mob. The corner is picked from the room's own blocks. Real key presses, and your own keys always win.");
            d.put("auto blood camp/go to portal when done", "Move Around only, off by default. When the Watcher says the Blood room is cleared you walk to 2 to 3 blocks from the boss portal and wait there. Once the Score Calculator reads 300 you walk in and stand inside it; if it already reads 300 you go straight in. Real key presses, your own keys always win, and it never leaves the Blood room any other way.");
            d.put("auto blood camp/best weapon", "Cheat, off by default. Before the Aura or the Trigger Bot kills a blood mob it holds the hotbar weapon that hits hardest by its own Damage, Strength and Crit Damage (a bow only if it is a shortbow). Never swaps in a tick that already sent a click or use.");
            d.put("pull and reclaim", "Cheat build: /autoreclaim also pulls each matching item out of your Ender Chest pages, backpacks and the first Accessory Bag page, reclaims it through /reclaim and puts it back where it was.");
            d.put("auto blood camp/kill silverfish", "Aura only, off by default. The Aura also kills silverfish in the Blood room you can see, only on ticks when no blood mob is being aimed at or is due, so it never delays a blood mob.");
            d.put("auto blood camp/move around", "Cheat, Aura only, off by default. Walks you with real W/A/S/D/Space presses to stay 3.5 to 8 blocks from where the mobs land, taps a key now and then like a player, and walks out of a Boomer's lit TNT (it goes off 3 s after the mob dies and hits within 5 blocks), never back toward one until it has gone off. Only while you stand in the Blood room (it never walks you in, and lets go of every key the moment you leave). Your own keys always win; it never leaves it or steps near lava, fire or a drop.");
        d.put("auto blood camp/rotation", "Aura only. Rotate: the humanized mouse turn to the mob. No Rotate: your camera never moves; your body turns to the mob for one tick, then the click goes, like Auto Simon Says. Rotate by default.");
            d.put("auto blood camp/miss percent", "Off at 0 (the default). On that share of kills one click goes out early on purpose and hits nothing, then the kill follows as usual. Aura: 2 to 4 ticks before the mob can be hit, or just beside it while the look is still turning in. Trigger Bot (Aura off): 2 to 4 ticks before a mob lands in your crosshair. The kill's own click is not delayed.");
            d.put("auto blood camp/look speed", "Aura, Rotate mode: how fast it turns to a mob, 1 (slow) to 10 (fastest). 5 by default. It also starts turning the moment a mob's spot is known, unless it is still killing another.");
            d.put("auto blood camp/human turn paths", "Aura, Rotate mode: the camera follows recorded-style human mouse turns instead of the formula turn. The turn paths download once (about 4 MB); until then the formula turn is used. Look Speed does not change these turns. Off by default.");
            d.put("auto blood camp/freecam mode", "The Aura turns only your body; your camera stays where you point it. Moving the mouse hands the aim straight back.");
            d.put("auto blood camp", "Cheat build: Blood Camp's Trigger Bot and Aura - they act on Blood Camp's predictions, with Blood Camp on or off.");
        }
        d.put("auto fairy souls/auto mode", "How it travels: Walk Only, Walk With Pearls, Etherwarp where it saves walking, or Fast Etherwarp the whole way (needs an etherwarp item in the hotbar).");
        d.put("croesus/highlight runs", "Marks each run in the Croesus menu by what is left in it: orange unclaimed, magenta with a key mark worth a Dungeon Chest Key, a teal outline not looked at yet, a gray-blue outline nothing left worth a key, a dark fill key already used.");
        d.put("croesus/unclaimed run color", "The tint and border color of a run you have not claimed anything from yet.");
        d.put("croesus/not looked at color", "A run you claimed one chest from whose chests have not been looked at since; drawn as a muted teal outline, no fill. Open the run once and it resolves. Never hidden.");
        d.put("croesus/color legend", "Adds a line to the Croesus info box showing what each run color means.");
        d.put("croesus/needs key color", "A run you claimed one chest from whose next chest is worth a Dungeon Chest Key under Auto Croesus's key settings. Never hidden.");
        d.put("croesus/opened run color", "A run you claimed one chest from, with nothing left worth a key.");
        d.put("croesus/key used color", "A run that is done: a key was used on its second chest.");
        d.put("croesus/reroll protection", "Blocks your click on a reward chest's Kismet Reroll Chest button while that chest's profit is over Protect Above (or prices have not loaded). Hold Ctrl to reroll anyway.");
        d.put("croesus/protect above", "Reroll Protection blocks a reroll when the chest's profit is over this.");
        d.put("croesus/kismet count", "Shows the Kismet Feathers in your inventory as the number on the Reroll Chest button.");
        d.put("croesus/croesus chests hud", "A HUD element with Croesus's unclaimed chests out of 60 (read from Hypixel's tab list) and your Kismet Feathers, in the Dungeon Hub and in dungeons.");
        d.put("croesus/chest warning at", "Warns in chat once Croesus's unclaimed chests reach this many.");
        d.put("croesus/hide opened runs", "Runs with nothing left to do are not drawn in the Croesus menu (hovering and clicking still work); runs worth a key are never hidden.");
        d.put("croesus/highlight free chest", "In a run's chest view, fills the most profitable chest green: the one to claim for free, when it makes a profit. Not shown once a chest of that run has been claimed.");
        d.put("croesus/highlight key chest", "In a run's chest view, fills orange the one chest worth coming back for with a Dungeon Chest Key.");
        d.put("croesus/free chest color", "The fill color of the free claim in a run's chest view.");
        d.put("croesus/key chest color", "The fill color of the chest worth a Dungeon Chest Key in a run's chest view.");
        d.put("croesus/open profit tracker", "Opens the /croesus tracker with your profit totals and big drops.");
        d.put("auto croesus/use chest keys", "Lets Auto Croesus spend a Dungeon Chest Key on a second chest (cheat build only).");
        d.put("auto croesus/price mode", "How Bazaar items in dungeon chests are priced: Insta-Sell or Sell Offer (Auction House items always use the lowest BIN).");
        d.put("croesus/price mode", "How Bazaar items in dungeon chests are priced: Insta-Sell or Sell Offer (Auction House items always use the lowest BIN).");
        d.put("auto croesus/use key based on", "What a key chest's profit must clear before a key is spent: your own number or the key's live price (cheat build only).");
        d.put("auto croesus/chest key min profit", "Minimum profit, after the key's price, for a key chest to be opened: 0 to 2,000,000 in 20k steps (cheat build only).");
        d.put("auto croesus/use kismets", "Lets Auto Croesus spend a Kismet Feather to reroll a poor Bedrock chest (cheat build only).");
        d.put("auto croesus/reroll below", "A Bedrock chest whose profit is less than this is rerolled with a Kismet Feather before any chest of the run is opened, then the run is judged again (cheat build only).");
        d.put("auto croesus/reroll by expected value", "Your own claims decide a Bedrock reroll instead of Reroll Below: it rerolls when your claimed Bedrock chests of that floor were worth more on average than this chest plus the Kismet Feather's price. With fewer than 10 claims of the floor, Reroll Below still decides (cheat build only).");
        d.put("auto croesus/f1", "Lets Auto Croesus spend a Kismet Feather on Floor 1 runs: green on, red off (cheat build only).");
        d.put("auto croesus/f2", "Lets Auto Croesus spend a Kismet Feather on Floor 2 runs: green on, red off (cheat build only).");
        d.put("auto croesus/f3", "Lets Auto Croesus spend a Kismet Feather on Floor 3 runs: green on, red off (cheat build only).");
        d.put("auto croesus/f4", "Lets Auto Croesus spend a Kismet Feather on Floor 4 runs: green on, red off (cheat build only).");
        d.put("auto croesus/f5", "Lets Auto Croesus spend a Kismet Feather on Floor 5 runs: green on, red off (cheat build only).");
        d.put("auto croesus/f6", "Lets Auto Croesus spend a Kismet Feather on Floor 6 runs: green on, red off (cheat build only).");
        d.put("auto croesus/f7", "Lets Auto Croesus spend a Kismet Feather on Floor 7 runs: green on, red off (cheat build only).");
        d.put("auto croesus/m1", "Lets Auto Croesus spend a Kismet Feather on Master Mode 1 runs: green on, red off (cheat build only).");
        d.put("auto croesus/m2", "Lets Auto Croesus spend a Kismet Feather on Master Mode 2 runs: green on, red off (cheat build only).");
        d.put("auto croesus/m3", "Lets Auto Croesus spend a Kismet Feather on Master Mode 3 runs: green on, red off (cheat build only).");
        d.put("auto croesus/m4", "Lets Auto Croesus spend a Kismet Feather on Master Mode 4 runs: green on, red off (cheat build only).");
        d.put("auto croesus/m5", "Lets Auto Croesus spend a Kismet Feather on Master Mode 5 runs: green on, red off (cheat build only).");
        d.put("auto croesus/m6", "Lets Auto Croesus spend a Kismet Feather on Master Mode 6 runs: green on, red off (cheat build only).");
        d.put("auto croesus/m7", "Lets Auto Croesus spend a Kismet Feather on Master Mode 7 runs: green on, red off (cheat build only).");
        d.put("auto croesus/reroll on floors", "The floors Auto Croesus may spend a Kismet Feather on; green is on, red is off. Click a floor to switch it (cheat build only).");
        d.put("secret/sound", "Picks which sound Secret Sound plays; left click cycles forward, right click back.");
        d.put("secret/volume", "Loudness of the secret sound, 0.0-1.0.");
        d.put("secret/pitch", "Pitch of the secret sound, 0.0-2.0; 1.0 is normal.");
        d.put("secret aura/in rooms", "Lets Secret Aura flip levers in dungeon rooms.");
        d.put("secret aura/chests", "Lets Secret Aura open secret chests and trapped chests in dungeon rooms.");
        d.put("secret aura/wither essence", "Lets Secret Aura click Wither Essence skulls.");
        d.put("secret aura/place redstone key", "Once a Redstone Key within 10 blocks is picked up, Secret Aura places it on the room's redstone block (once per key, never while you hold a block).");
        d.put("secret aura/redstone key", "Lets Secret Aura pick up Redstone Key skulls, at the Skull Range. Only the real key's skin is clicked, never a decorative head.");
        d.put("secret aura/swing hand", "Plays your arm swing each time Secret Aura clicks something.");
        d.put("secret aura/pause while sneaking", "Stops Secret Aura while you hold sneak.");
        d.put("secret aura/no rotate (flags grim)", "Off: Secret Aura and Lever Aura turn your body to a block before clicking it, which draws no flags. On: they never turn and click on the look the server already has, so a block you are not facing flags GrimAC.");
        d.put("secret aura/only in boss", "No Rotate applies only in the boss. In rooms the auras turn to the block first.");
        d.put("secret aura/range", "How close a chest or lever must be to be clicked, 2.1 to 4.5 blocks from your eyes to the edge of the block.");
        d.put("secret aura/skull range", "How close a Wither Essence skull or Redstone Key must be to be clicked, 2.1 to 4.5 blocks from your eyes to the edge of the block. Default 4.5.");
        d.put("secret aura/click cooldown", "Minimum time between Secret Aura clicks, in ms (50-1000).");
        d.put("secret aura/boss lever cooldown", "Cheat build only. The wait in ms between boss lever flicks, 50-1000 (50 is one a game tick). An unflicked lever in range goes as soon as the wait since the last flick is over; nothing is sent while none is waiting. Each wait varies a little.");
        // Stat Bars moved into Health and Mana Bars on 2026-10-04; keys re-scoped with it (docs/LESSONS.md).
        // Redone 2026-10-07 (killer560: "way too complicated looking"): Armor Bar became Armor Bar, Hypixel Stat Text
        // became Hide Hypixel Stat Text in the new Text section, and the per-readout Scale slider went (the HUD editor
        // sets the same scale). The always-on Object Hider bar hides below had no description until then.
        d.put("mask invincibility/spirit", "Whether you own Spirit Mask; controls its HUD timer and Auto Mask.");
        d.put("mask invincibility/bonzo", "Whether you own Bonzo's Mask; controls its HUD timer and Auto Mask.");
        d.put("mask invincibility/phoenix", "Whether you own a Phoenix Pet; controls its HUD timer and Auto Mask.");
        d.put("mask invincibility/item icons", "Draws each item's real texture next to its timer.");
        d.put("mask invincibility/hide mask names", "Shows only the icon and the time, dropping the mask name label.");
        d.put("mask invincibility/only in dungeons", "Hides the HUD outside a dungeon run.");
        d.put("mask invincibility/boss only", "Hides the HUD until the boss fight starts.");
        d.put("mask invincibility/announce to party", "Sends a /pc message to your party when a mask or Phoenix pops.");
        d.put("auto mask/auto mask", "Cheat build: Auto Mask as a whole - off, nothing here swaps masks or Phoenix for you. Needs Mask Invincibility on.");
        d.merge("auto superboom", "Also swaps for P3 gates (during P3), crypt and prince tombs.", (a, b) -> a + " " + b);
        d.put("auto mask/mode", "Keybind: swaps only when you press the Swap Key. Full Auto: swaps on its own once the mask you wear (or Phoenix) procs.");
        d.put("auto mask/swap key", "Keybind mode: press to put on a mask when you wear none, or swap to your other mask when you do (Phoenix where Swap Order puts it first). Skips anything on cooldown. Click, then press a key or mouse button; Escape or Backspace clears it.");
        d.put("auto mask/swap order", "What a swap goes to next. Mask First: your other mask, then Phoenix. Phoenix First: summon Phoenix through the pet menu or rod, then the masks.");
        d.put("auto mask/swap to spirit", "Auto Mask may swap to Spirit Mask. Off: it is skipped in both modes, wherever it sits in Swap Order. Does not change the HUD timer switch on Mask Invincibility.");
        d.put("auto mask/swap to bonzo", "Auto Mask may swap to Bonzo's Mask. Off: it is skipped in both modes, wherever it sits in Swap Order. Does not change the HUD timer switch on Mask Invincibility.");
        d.put("auto mask/swap to phoenix", "Auto Mask may swap to your Phoenix Pet. Off: it is skipped in both modes, wherever it sits in Swap Order. Does not change the HUD timer switch on Mask Invincibility.");
        d.put("auto mask/dungeons only","Auto Mask never swaps outside the Catacombs.");
        d.put("auto mask/boss only", "Auto Mask swaps only in the floor's boss fight, never during the clear. Implies Dungeons Only.");
        d.put("auto mask/swap step delay", "Pause between each step of an automatic swap, in whole game ticks, 0 to 40 (20 a second, so 40 is 2 seconds); higher is safer on a laggy server.");
        d.put("auto mask/return to slot", "Switches back to what you were holding once the rod has been thrown.");
        d.put("auto mask/phoenix route", "How an automatic swap puts Phoenix out: throw your rod, or open /pets and click it.");
        d.put("thorn triggerbot", "Cheat build: in the F4/M4 Thorn fight, holds right click while you hold the Tribal Spear, so its throw keeps Thorn stunned. Only while your crosshair is on Thorn with no block in the way.");
        d.put("triggerbot toggle keybind", "A key that turns Secret Triggerbot on and off in game, as its switch does. None by default. Click, then press a key or mouse button; Escape, Backspace or Delete clears it.");
        d.put("scanner toggle keybind", "A key that turns the Structure Scanner on and off in game, as its switch does. None by default. Click, then press a key; Backspace clears it.");
        d.put("mask keybinds", "While you have the /stats menu open, a key equips Spirit Mask or Bonzo's Mask: one click in that menu per press, so each press swaps to the other mask. Only a mask on its proc cooldown is refused, with its time left in chat.");
        d.put("mask keybinds/equip mask key", "The key that equips a mask while the /stats menu is open. Escape, Backspace or Delete clears it.");
        d.put("mask keybinds/order", "Which mask it tries first: Spirit First or Bonzo First. If that one is on cooldown it equips the other. Left or right click switches.");
        d.put("mask keybinds/dungeons only", "The key only works in dungeons.");
        d.put("mask keybinds/boss only", "The key only works in a boss fight.");
        d.put("wither boss triggerbot", "Cheat build: in the F7/M7 boss, clicks the wither bosses you picked (Goldor by default) while your crosshair is on them, from any range. Never a boss that is dead or dying.");
        d.put("wither boss triggerbot/delay", "Time between clicks, 50-1000 ms, randomized between the two ends of the range.");
        d.put("wither boss triggerbot/click type", "Attack is a left click: an attack in melee reach, the swing alone from further (what a Terminator or a mage beam fires on). Use is a right click for a Terminator or Juju shot.");
        d.put("wither boss triggerbot/aim delay", "How long your crosshair must stay on the boss before it clicks, 0-500 ms. Clicks go out on the game tick, so it rounds up to whole 50 ms ticks.");
        d.put("wither boss triggerbot/hit maxor", "The triggerbot clicks Maxor in P1 (F7/M7) while your crosshair is on him. Never a boss that is dead or dying.");
        d.put("wither boss triggerbot/hit storm", "The triggerbot clicks Storm in P2 (F7/M7) while your crosshair is on him. Never a boss that is dead or dying.");
        d.put("wither boss triggerbot/hit goldor", "The triggerbot clicks Goldor in P3 (F7/M7) while your crosshair is on him. Never a boss that is dead or dying.");
        d.put("wither boss triggerbot/hit necron", "The triggerbot clicks Necron in P4 (F7/M7) while your crosshair is on him. Never a boss that is dead or dying.");
        d.put("wither boss triggerbot/wither aimbot", "Cheat build: in the F7/M7 boss, smoothly turns your view onto the boss wither of the phases picked below, from any range. Moving your mouse pauses it for half a second. Off by default.");
        d.put("wither boss triggerbot/auto hit", "The aimbot also clicks the boss while your crosshair is on him, at this card's Delay and Click Type. Off: it only aims.");
        d.put("wither boss triggerbot/hold left click", "The aimbot only turns while you hold your attack key; let go and your view is yours again.");
        d.put("wither boss triggerbot/maxor", "The aimbot works on Maxor (Phase 1).");
        d.put("wither boss triggerbot/storm", "The aimbot works on Storm (Phase 2).");
        d.put("wither boss triggerbot/goldor", "The aimbot works on Goldor (Phase 3).");
        d.put("wither boss triggerbot/necron", "The aimbot works on Necron (Phase 4).");
        d.put("wither boss triggerbot/mage", "Works while you are playing Mage. With every class on it also works when your class is unknown.");
        d.put("wither boss triggerbot/tank", "Works while you are playing Tank.");
        d.put("wither boss triggerbot/healer", "Works while you are playing Healer.");
        d.put("wither boss triggerbot/archer", "Works while you are playing Archer.");
        d.put("wither boss triggerbot/berserker", "Works while you are playing Berserker.");
        d.put("secret/secrets hud", "Shows the secrets found in your current dungeon room over its total, as a small movable HUD.");
        d.put("auto routes/breaker style", "How a route breaks the blocks of its breaker nodes, linger and re-digs, apart from the Breaker Aura card. Breaker Aura: whatever that card is set to. Legit Multi Break: one aimed dig every tick, clean on both GrimAC configs. Burst Multi Break: every block in reach in one tick, up to your charges; newest GrimAC flags it (MultiBreak, RotationBreak), by design.");
        d.put("auto routes/one tick breaker (flags grim)", "A breaker node breaks every block in reach in one tick on whatever look you have, with no turn, exactly like Breaker Aura's Burst Multi Break; your charges are the only limit and obsidian keeps its held dig. Flags GrimAC's experimental checks (MultiBreak, and RotationBreak on a block you are not looking at); Hypixel is not known to check it. While on it is used instead of the Breaker Style.");
        d.put("auto routes/progress hud", "A movable HUD with the current room's route progress, or the plan of a running Dungeons Autopilot; move it in the HUD editor.");
        d.put("auto routes/progress rooms", "How many upcoming rooms the Progress HUD lists after the one under way. Any more show as a +N more line.");
        // 2026-09-27 regroup: one toggle per Catacombs floor now covers that floor's Master Mode
        // shortcut too (killer560: "clump them into groups like catacombs/mastermode as one toggle for
        // each floor"), and Kuudra's toggles moved onto the same Group-keyed entries - see
        // CommandShortcutsFeature.Group.
        // 2026-10-07: what each one sends lives here now - the tab no longer prints it beside the toggle
        // (killer560: "Remove all that extra text next to f0 f1 f2 command shortcuts").
        d.put("hide effect icons (hud)", "Also hides the effect icons vanilla draws in the top right of the screen while you play. Off by default.");
        d.put("video browser/site", "Which site opens in the companion window.");
        d.put("video browser/url", "The web address to open when Site is set to Custom URL.");
        d.put("video browser/placement", "Where the window sits: anchored to a screen edge, at a custom spot, or bouncing like a DVD logo.");
        d.put("video browser/edit window", "Gives the window a title bar so you can drag it to move and resize it, then turn off to save.");
        d.put("video browser/zoom", "Sets the page's zoom level when the window launches.");
        d.put("video browser/auto scroll", "Goes to the next video when the one playing ends, or loops back to its start as YouTube Shorts do, the same as your Next key. Off by default.");
        d.put("video browser/comments scroll guard", "YouTube Shorts only: stops Next/Previous from scrolling the feed while comments are open.");
        d.put("video browser/sign in to youtube", "Opens a normal browser window so you can sign in to your account by hand.");
        d.put("profiles/rename", "Turns this profile's name into a box: type the new name, then Save or Enter.");
        d.put("fade color", "Turns your display name into a two-color gradient instead of one flat color.");
        d.put("animation speed", "How fast your name's Wave or Pulse runs, from 0.25x to 3x.");
        d.put("party interop/share dungeon data with party", "Shares your dungeon info (rooms, secrets, mimic, dragons) with your party over the mod relay. At the end of a run it also sends your own secret count, only the number, to party members running this mod.");
        d.put("party interop/cross-mod bridge", "Shares dungeon data both ways with users of Devonian and Odin.");
        d.put("party interop/devonian bridge", "Shares room secret counts with Devonian users in your dungeon party.");
        d.put("party interop/odin bridge", "Shows Odin users' Melody progress in F7/M7 P3 (and shares yours if Share My Progress is on), and swaps found secrets and room places with Odin users' map sync for the whole run, yours only if Share Dungeon Data With Party is on.");
        d.put("full block/width", "How wide the hitbox is; far left is normal, far right is a full block.");
        d.put("full block/lights device", "On F7 and M7, only the Lights device levers that solve it get the bigger hitbox; the others keep their normal shape. Off by default.");
        d.put("full block/height", "How tall the hitbox is; far left is normal, far right is a full block.");
        d.put("full block/length", "How far the hitbox reaches; far left is normal, far right is a full block.");
        d.put("full block/button shape", "Flat covers the face the button sits on, Full is the whole block, Custom lets you set the size.");
        d.put("full block/lever shape", "Full is the whole block; 1.8.9 is the small lever box Minecraft 1.8.9 used; Custom lets you set the size yourself. Right click goes back.");
        d.put("full block/chest shape", "Full is the whole block; Custom lets you set the size yourself.");
        d.put("full block/essence shape", "Full is the whole block; Custom lets you set the size yourself.");
        d.put("blood camp/timer text scale", "Size of the countdown text on each blood mob's box, 1x-4x.");
        d.put("blood camp/timer text color", "Color of the countdown text on each blood mob's box. White by default; the picker has a reset.");
        d.put("blood camp/spawn line", "Draws a cyan line from each blood mob's skull in the wall to the spot it will land, through walls.");
        d.put("blood camp/spawn line width", "Line thickness for Spawn Line, 1-10.");
        d.put("blood camp/countdown start sound", "Plays a sound when a blood mob's countdown starts (its landing box appears). Mobs starting together make one sound.");
        d.put("blood camp/kill sound", "Plays a sound once per blood mob, on the tick the Trigger Bot is to hit it: its kill timer moved by Trigger Offset (none with Never Miss on), and not before the Kill Popup's KILL. Mobs due together make one sound.");
        d.put("blood camp/start sound type", "Which sound Countdown Start Sound plays. Left click cycles forward, right click back.");
        d.put("blood camp/kill sound type", "Which sound Kill Sound plays. Left click cycles forward, right click back.");
        d.put("blood camp/sound volume", "Volume of the Kill Sound, 0-1.");
        d.put("blood camp/mobs left hud", "Blood Camp Stats HUD: every blood mob the camp still needs, alive or not spawned yet, read off The Watcher's boss bar. Reads 1 only when one mob is left in the whole camp; ? when his bar is not in sight and more mobs are due.");
        d.put("blood camp/mob ticks hud", "Blood Camp Stats HUD: server ticks lost to slow kills - every tick from the kill timer to the first kill, then every tick a blood mob is alive on the floor.");
        d.put("blood camp/camp lag hud", "Blood Camp Stats HUD: how long the server lagged since the Watcher's greeting.");
        d.put("blood camp/predict end camp time", "Blood Camp Stats HUD: a Camp Ends line with the estimated time until the camp clears, re-estimated on every kill. An estimate, never exact.");
        d.put("blood camp/party message", "The moment the camp clears (the Watcher's \"You have proven yourself\"), sends the mob ticks lost to party chat if you camped the Blood Room.");
        d.put("blood camp/send for any class", "Sends the party message even when someone else camped: the ticks are counted from any room the blood mobs are loaded in.");
        d.put("blood camp/include camp lag", "Adds the server lag during the camp to the party message.");
        d.put("advanced position/advanced position", "Shows your exact X, Y and Z as a small movable HUD.");
        d.put("advanced position/decimal places", "How many decimal places the HUD shows (0-8).");
        d.put("advanced position/show facing", "Adds your yaw and pitch to the HUD.");
        d.put("advanced position/show block", "Adds the integer block position (X, Y, Z) you're currently standing on.");
        d.put("advanced position/show velocity", "Adds your velocity in blocks per tick.");
        d.put("add jump node", "Places a Jump node that makes you jump when you walk into it, without ending a Walk or Run.");
        d.put("label color", "Node's Color draws each label in its node's color; Fixed uses one color for all labels.");
        d.put("rewind 1 tick key", "Keybind: one tick back in time. Refused on Hypixel (instant ban).");
        d.put("forward 1 tick key", "Keybind: one tick forward again. Refused on Hypixel (instant ban).");
    }

    /** Auto Inventory Sorter and Auto Sell (killer560, 2026-09-27). Bare (unscoped) keys - both labels are
     *  distinctive mod-wide, so there's no collision to scope against by top-level tab name. */
    private static void invSortAndAutoSell(Map<String, String> d) {
        d.put("auto inventory sorter", "Re-arranges your inventory into a saved layout, by key or /invsort apply <name>.");
        d.put("customize custom item", "Search every Minecraft and Hypixel item and apply one's look to the selected item. Clear there takes it off again.");
        d.put("customize custom color", "The selected item's color, Hypixel skin, trim color and trim pattern, each with its own clear button.");
        d.put("clear changes", "Removes every change from the selected item.");
        d.put("copy look", "Click this, then another item in the grid: that item takes every change the selected item has.");
        d.put("skin", "Hypixel item skins that fit this item, found by its id, so starred, recombed and fragged items find theirs. N/A when the item has none.");
        d.put("clear skin", "Takes the item's skin off.");
        d.put("reset color", "Puts the item's own color back.");
        d.put("trim color", "The trim's material color, from the trims the game has. Off leaves the real trim alone.");
        d.put("trim pattern", "The trim's pattern; the preview's armor stand wears it so you can see it.");
        d.put("clear trim color", "Takes the trim color off.");
        d.put("clear trim pattern", "Takes the trim pattern off.");
        d.put("hypixel dyes...", "Opens every Hypixel dye; picking one sets this color. Clear Dye puts the item's own color back.");
        d.put("open layouts folder", "Opens the folder holding your saved inventory layouts.");
        // Auto Anvil (killer560, 2026-10-07). Scoped under its own tab name: Min/Max Delay and Close When Done are
        // generic labels other tabs use too.
        d.put("clear wither doors", "Cheat build only. Shows every wither door and the green room door as glass, so you see through them. Glass is a full block like the door's own blocks, so where you can walk and stand does not change, and only your client shows it: the server is told nothing. When a door opens, or when you turn this off or leave the dungeon, the real blocks come back. The blood door is left alone.");
        d.put("hide door break particles", "Cheat build only. No block particles from wither, blood or green room doors: not while you dig them and not when they break. Other blocks keep theirs. Works with Clear Wither Doors off too.");
        d.put("fingerprint scramble", "Makes what your game tells a server about itself read as a plain vanilla game: the client name, mod channels, language and options, text sent back from signs and anvils, chunk loading speed, F3 chart requests, resource pack answer timing and telemetry. The cheat build also hides your mouse sensitivity. Login parts apply from your next join. It cannot hide what you do, your account or your IP address.");
    }

    /** Custom Party Finder (killer560's to-do item 1, 2026-10-18). Scoped to the tab's name. */
    private static void autoAcceptInvites(Map<String, String> d) {
        // killer560, 2026-10-20 (partyinvites/).
    }

    private static void customPartyFinder(Map<String, String> d) {
    }

    private static void bazaarFlip(Map<String, String> d) {
        d.put("menu speed", "How fast the flipper clicks through Bazaar and Instant Buy menus, 1 (cautious) to 10 (fastest).");
        d.put("hide mouse cursor", "With Stream Safe off: while auto terminal clicks are landing, the real mouse pointer is hidden and no pointer is drawn, so a screen share shows nothing moving. It comes back as soon as the clicks stop.");
        d.put("stream safe", "On: auto terminal clicks come from a drawn mouse pointer that moves like a hand (curves, misses, overshoots, a varied order) and clicks only once it is on the slot, so a stream looks like you playing. Off: the Min and Max delays, and no pointer is drawn.");
        d.put("cursor speed", "How fast the Stream Safe pointer moves, in percent of a typical hand, 50-300%. Clicks wait for it, so slower is slower.");
        d.put("reaction time", "The usual pause before the Stream Safe pointer starts each move, 60-400 ms (130 by default); each pause varies round it.");
        d.put("miss chance", "How often a Stream Safe move lands a little off (the slot edge or the next slot) and corrects before clicking, 0-30%. A wrong click is never sent.");
        d.put("overshoot chance", "How often a Stream Safe move carries past the slot and comes back before clicking, 0-50%.");
        d.put("streamer mode", "Run /streamer to turn it on, and again to turn it off. The option below says what it does while it is on: Disable cheats stops every automated action, and either option hides the cheat parts of the menu.");
        d.put("stream safe", "Cheat build, Windows: the chosen features draw in a window over the game that screen capture skips, so OBS, Discord, ShadowPlay, the Windows recorder and F2 screenshots show your game without them while you still see them. A phone filming your screen sees everything, and what the cheats do (aim, clicks, movement) is still seen.");
        d.put("stream safe/all features", "Every feature that supports Stream Safe draws hidden from capture. Turns Only Certain Features off and keeps what you ticked there. Never hidden: chat lines, the mod menu, slot highlights inside open menus, changed views of the world (Freecam, X-Ray style views) and what the cheats do.");
        d.put("stream safe/only certain features", "Only the features you tick below draw hidden from capture. Turns All Features off.");
        d.put("stream safe/hud elements", "Ticks or unticks every cheat HUD below: the Blink bars, the Auto Routes progress list, the AP3 stopwatch and reminder, the Auto Clear Status box, the Map Cycler lines and the Funny Map. ON while all of them are ticked.");
        d.put("stream safe/blocks and waypoints", "Ticks or unticks every block highlight below, with its labels and lines: AP3, Auto Routes, Blink, Breaker Aura, Blood Rush, Wither Doors and P3 terminal boxes, and the glass of Clear Wither Doors and I Hate Diorite. ON while all of them are ticked.");
        d.put("stream safe/mobs", "Ticks or unticks every mob, player and item highlight below, with its names: Mob ESP, Teammates, Livid, Thorn ESP, Door Keys and Egg ESP. ON while all of them are ticked.");
        d.put("stream safe/mob esp", "Mob ESP's through-walls boxes and the tracers go to the hidden window; Glow shows there as an outline box. The legit boxes on mobs you can see stay in the game. In exclusive fullscreen Windows may not show them: use borderless.");
        d.put("stream safe/ap3", "AP3 node boxes, lines and labels go to the hidden window.");
        d.put("stream safe/ap3 hud", "The AP3 stopwatch and Force Dungeon reminder go to the hidden window.");
        d.put("stream safe/auto routes", "Auto Routes spots, lines and labels go to the hidden window.");
        d.put("stream safe/auto routes hud", "The Auto Routes progress list goes to the hidden window.");
        d.put("stream safe/blink", "The Blink position boxes go to the hidden window.");
        d.put("stream safe/blink hud", "The Blink bars and text go to the hidden window.");
        d.put("stream safe/blood rush", "While Through Walls or Whole Rush Path is on, the Blood Rush boxes and labels go to the hidden window. The current and next room's legit boxes stay in the game.");
        d.put("stream safe/breaker aura", "Breaker Aura's block boxes go to the hidden window.");
        d.put("stream safe/door keys", "While Through Walls is on, the key highlight goes to the hidden window. The legit highlight stays in the game.");
        d.put("stream safe/egg esp", "Egg ESP boxes go to the hidden window.");
        d.put("stream safe/livid solver", "While its through-walls highlight is on, the Livid box and tracer go to the hidden window. The legit highlight stays in the game.");
        d.put("stream safe/p3 terminal esp", "While Through Walls is on, the terminal and device boxes go to the hidden window. The legit boxes stay in the game.");
        d.put("stream safe/teammates", "While Through Walls is on, teammate boxes and names go to the hidden window. Teammates in sight keep the legit box in the game.");
        d.put("stream safe/thorn esp", "Thorn ESP boxes go to the hidden window while anything shows through walls; Glow shows there as an outline box. Targets in sight keep the legit highlight in the game.");
        d.put("stream safe/wither doors", "While Show All Doors is on, the door boxes, lines and labels go to the hidden window. The held map's doors stay in the game.");
        d.put("stream safe/auto clear status hud", "The Auto Clear and Autopilot status box goes to the hidden window.");
        d.put("stream safe/map cycler hud", "The Map Cycler rooms lines go to the hidden window.");
        d.put("stream safe/clear wither doors", "The doors are shown as their real blocks: glass in the world cannot be kept out of a recording, so while this is covered the doors stay solid for you too.");
        d.put("stream safe/i hate diorite", "Storm's pillars are shown as diorite: glass in the world cannot be kept out of a recording, so while this is covered the pillars stay solid for you too.");
        d.put("stream safe/funny map", "Viewers see the normal Dungeon Map (no mimic room) while you see the Funny Map, on the HUD map only: the Interactive Map and other Funny Map extras stay visible. In exclusive fullscreen you see the normal map too.");
        d.put("streamer mode/option", "What Streamer Mode does while it is on: Disable cheats refuses every automated action, Hide cheat UI only hides them.");
        d.put("zoom", "Hold the zoom key to narrow the view. While it is held, the mouse wheel changes the zoom.");
        d.put("see other mod users", "Shows a tag before the name of every player who shows as a mod user (a bold K: orange for legit, red for cheat). Off by default.");
        d.put("show me as a mod user", "Lets other mod users see that you run the mod. Off by default; nobody sees your variant until you turn this on.");
        d.put("show as", "Which variant you show to others: legit (an orange K) or cheat (a red K). Only the cheat build can show cheat.");
        d.put("cape", "Wear a cape: the Design set below. Only your own player shows it; other players see their own cape.");
        d.put("cape/design", "One of the built-in capes (each carries the mod logo in its colors), or Make Your Own to choose a pattern and two colors. Kept while the Cape switch is off.");
        d.put("cape/design make your own...", "Opens the designer of the Make Your Own cape: pick its pattern and two colors, paint single pixels, and save, copy or load designs.");
        d.put("bazaar pick", "Ranks by profit per unit times units sold a week: buy at the cheapest sell offer, sell into the best buy order.");
        d.put("npc pick", "Ranks by profit per unit: buy at the cheapest sell offer, sell to the NPC at its listed price.");
    }

    private static void crosshair(Map<String, String> d) {
        // Keyed by the sub-tab name "Custom Crosshair" (a section of General since 2026-10-07; it was the top-level
        // "Crosshair" tab). The bare key is its accordion header in General.
        d.put("custom crosshair/custom crosshair", "Replaces the vanilla crosshair with the one you design here (both builds).");
        d.put("custom crosshair/crosshair preview", "Your crosshair at its real in-game size. Click for another background, right click to go back; the strip below previews movement spread, recoil and target colors.");
        d.put("custom crosshair/style", "Cross, T-Shape (no top arm), X (the cross turned 45 degrees), Dot, Circle, or Cross + Circle. Right click goes back.");
        d.put("custom crosshair/size mode", "GUI Scale: sizes follow your GUI Scale, and your monitor too while Auto Scale is on. Screen Pixels: one unit is one screen pixel on any monitor.");
        d.put("custom crosshair/scale", "Multiplies every size at once.");
        d.put("custom crosshair/center dot", "Adds a dot in the middle of any style.");
        d.put("custom crosshair/top arm", "Shows the top line of the cross.");
        d.put("custom crosshair/bottom arm", "Shows the bottom line of the cross.");
        d.put("custom crosshair/left arm", "Shows the left line of the cross.");
        d.put("custom crosshair/right arm", "Shows the right line of the cross.");
        d.put("custom crosshair/length", "How long each line is.");
        d.put("custom crosshair/thickness", "How thick each line is. Sizes are rounded to whole screen pixels so lines stay sharp.");
        d.put("custom crosshair/gap", "Space between the center and each line; negative makes the lines overlap through the middle.");
        d.put("custom crosshair/dot size", "Size of the center dot.");
        d.put("custom crosshair/circle radius", "Radius of the circle.");
        d.put("custom crosshair/circle thickness", "Line width of the circle.");
        d.put("custom crosshair/rotation", "Turns the whole crosshair. Multiples of 90 stay pixel-perfect.");
        d.put("custom crosshair/color", "Main crosshair color, with transparency.");
        d.put("custom crosshair/chroma", "Cycles the main color through the rainbow (keeps its transparency).");
        d.put("custom crosshair/chroma speed", "How fast Chroma cycles.");
        d.put("custom crosshair/invert blend", "Inverts whatever is behind the crosshair, like vanilla's. Use white for a full inversion.");
        d.put("custom crosshair/separate dot color", "Gives the center dot its own color.");
        d.put("custom crosshair/dot color", "Color of the center dot.");
        d.put("custom crosshair/outline", "Draws a border around every part of the crosshair.");
        d.put("custom crosshair/outline thickness", "How thick the outline is.");
        d.put("custom crosshair/outline color", "Color of the outline.");
        d.put("custom crosshair/spread when moving", "Opens the gap by half the Spread Amount while you walk.");
        d.put("custom crosshair/spread when sprinting", "Opens the gap by the Spread Amount while you sprint.");
        d.put("custom crosshair/spread when jumping", "Opens the gap by the Spread Amount while you are in the air.");
        d.put("custom crosshair/spread amount", "How far the lines (and the circle) move out when spreading.");
        d.put("custom crosshair/recoil on attack", "Kicks the crosshair outward each time you swing.");
        d.put("custom crosshair/recoil amount", "How far the recoil kick goes.");
        d.put("custom crosshair/color on entity", "Changes color while you are aiming at an entity in reach.");
        d.put("custom crosshair/entity color", "Color while aiming at an entity.");
        d.put("custom crosshair/color on block", "Changes color while you are aiming at a block in reach.");
        d.put("custom crosshair/block color", "Color while aiming at a block.");
        d.put("custom crosshair/attack indicator", "Shows vanilla's attack cooldown under the crosshair (when vanilla's Attack Indicator option is set to Crosshair).");
        d.put("custom crosshair/hide in menus", "Hides the crosshair while a menu is open (chat does not count).");
        d.put("custom crosshair/show in third person", "Keeps the crosshair in third person, where vanilla hides it.");
        d.put("custom crosshair/save preset", "Saves the current look under the typed name, in the config folder.");
        d.put("custom crosshair/load", "Loads this saved preset.");
        d.put("custom crosshair/delete", "Deletes this saved preset; click twice to confirm.");
        d.put("custom crosshair/copy code", "Copies a short code for this crosshair to the clipboard, to share.");
        d.put("custom crosshair/paste code", "Applies a crosshair code from the clipboard.");
        d.put("custom crosshair/reset to default", "Puts every crosshair setting back to the default look (keeps it on or off).");
    }

    /** Hover text added or rewritten by the 2026-10-20 settings sweep. */
    private static void settingsSweep(Map<String, String> d) {
        d.put("auto routes/height", "How tall each node's box is, in blocks (0.1 to 1.0). A node fires when your body is inside its box.");
        d.put("auto routes/mimic timeout", "How long the Spirit Sceptre keeps hitting a trapped chest's mimic before the route moves on, 0.5 to 10 s.");
        d.put("auto routes/crypt attack time", "How long a crypt node keeps attacking before the route moves on, in case the undead walk out of reach. 0.5 to 10 s.");
        d.put("auto routes/etherwarps per second", "The pace of chained etherwarps, 1 to 20 a second. It is a spacing between warps, not a per-second budget.");
        d.put("add crypt node key", "Keybind for /ar add crypt: a node that kills the crypt you look at with the Crypt Weapon.");
        d.put("add bat node key", "Keybind for /ar add bat: a node that uses the Bat Weapon straight down until a secret bat near you dies.");
        d.put("add jump node key", "Keybind for /ar add jump <n>: a node that jumps once.");
        d.put("add unsneak node key", "Adds a node that lets go of sneak where you stand (same as /ar add unsneak).");
        d.put("breaker aura/edit mode", "ON: Breaker Aura breaks nothing, so you can change its picked blocks without it swinging (cheat build only).");
        d.put("breaker aura/triggerbot", "Breaks a picked block only while your crosshair is on it. Picked blocks in reach that you are not looking at are left alone, and Breaker Aura never turns your view to reach them. Cheat build only. OFF: every picked block in reach is broken, turning the body toward it when needed.");
        d.put("breaker aura/legit multi break", "Every picked block in reach is broken back to back, one each tick with no gap and no cooldown between them, each on a look the server already has, and Auto Routes breaker nodes do the same. Flags no GrimAC check. OFF: one block per break cycle (Cooldown). Turning it on turns Burst Multi Break off.");
        d.put("breaker aura/burst multi break (flags grim)", "Breaks every block in reach in the same tick on whatever look you have, exactly like the old Multi Break; the Cooldown waits after each burst. Flags GrimAC's experimental checks (MultiBreak, and RotationBreak on a block you are not looking at); Hypixel is not known to check it. Turning it on turns Legit Multi Break off.");
        d.put("breaker aura/pick block key", "Look at a block and press this key to pick it, or unpick it if it is already picked. Default ; (semicolon).");
        d.put("breaker aura/clear picked", "Unpicks every block in the active Breaker Aura config (the number is how many are picked).");
        d.put("optimized solutions", "Trades room for a late click for speed: Timing Precision then sets how fast and how tight the solutions are. Off, every lever click may be 0.4 seconds off. Auto Water Board ignores this row: it always plays its own fastest clicks.");
        d.put("timing precision", "How far off its time each lever click may be, 0-0.4 seconds. 0.4 is the same as Optimized Solutions off. The lower it is, the faster the solutions: less room for an early or late click and quicker walks between levers. New clicks after a mistake follow it, and a click off by more than this counts as a mistake. Auto Water Board ignores this row: it always plays its own fastest clicks.");
        d.put("replan reaction time", "How long after a mistake the first new click is due once the new clicks appear, 0-3 seconds. The solver works out where the water will be by then and starts from there, with a countdown over every lever right away. Auto Water Board ignores this row.");
        d.put("line color", "Color of the Ice Fill route line. Click to pick a color.");
        d.put("auto e-table", "Cheat build: plays the Experimentation Table for you - opens Chronomatron or Ultrasequencer, plays, claims and buys renews. Escape or the Emergency Cancel Key (Home) stops a run, and no other key or click does; you can finish the board by hand and the solver follows. Off by default.");
        d.put("skip grand xp bottles", "Superpairs skips Grand Experience Bottles only; Titanic bottles are still paired (cheat build).");
        d.put("skip guardian pets", "Superpairs skips Guardian pets of every rarity (cheat build).");
        d.put("interactive map/class colors", "Outlines each player's map marker in their dungeon class color.");
        d.put("go + secret key", "Cheat build: while the map is open, paths you to the room under your cursor and runs its secret route.");
        d.put("secret waypoints/wither essence color", "Color of the wither essence waypoints.");
        d.put("secret waypoints/bat color", "Color of the bat waypoints.");
        d.put("secret waypoints/redstone key color", "Color of the redstone key waypoints.");
        d.put("secret waypoints/lever color", "Color of the lever waypoints.");
        d.put("open bazaar", "Opens the Bazaar browser now. Without an active Booster Cookie it says why it cannot.");
        d.put("max new orders", "Caps the new orders and Insta Buys the Bazaar Flipper places in a session: 1 to 10, or Infinite at the far right for no cap. Stock it already bought is always sold first. Stop At Max Orders says what happens when the cap is reached.");
        d.put("hide players/distance", "Only hides players within this many blocks of you. Right end = no limit.");
        d.put("hide players/object hider is off", "Hide Players works through Object Hider's own switch, and that is off, so nobody is hidden yet. Click to turn it on.");
        d.put("hide players/dungeon only", "Only hides players while you are in a dungeon.");
        d.put("hide players/boss only", "Only hides players during a boss fight.");
        d.put("hide players/only in chosen phases", "Only hides players during the clear or the Floor 7 and Master 7 boss phases you pick below. With none picked, nothing is hidden.");
        d.put("hide players/phase 1", "Hides players during Phase 1 (Maxor).");
        d.put("hide players/phase 2", "Hides players during Phase 2 (Storm).");
        d.put("hide players/phase 3", "Hides players during Phase 3 (Goldor).");
        d.put("hide players/phase 4", "Hides players during Phase 4 (Necron).");
        d.put("hide players/phase 5", "Hides players during Phase 5 (the Wither King (Master 7)).");
        d.put("hide recipe book button", "Hides the recipe book button in crafting screens.");
        d.put("etherwarp waypoints/clear this room", "Deletes every etherwarp waypoint in the room you are in.");
        d.put("prefix key opens chat", "Typing the Alternate Prefix character in game opens the chat with it already typed, like / does. Not for a letter or digit, which would clash with its keybind.");
        d.put("etherwarp waypoints/color", "Marker color for etherwarp nodes.");
        d.put("order helper/expired color", "The color of the slot Highlight Expired draws on an expired order.");
        d.put("order helper/highlight auction house", "In Manage Auctions and Your Bids, colors an auction green when it can be claimed and red when it has expired.");
        d.put("mask invincibility/proc title", "Shows a title when a mask's invincibility pops (for example Bonzo's Mask Popped!).");
        d.put("room alert sound", "Plays a pling when a Room Cleared or Secrets Done alert shows. Off keeps the alert silent.");
        d.put("key spawn sound", "Plays a pling when a Wither or Blood Key spawns. Off keeps the alert silent.");
        d.put("rare room sound", "Plays a pling when a rare room alert shows. Off keeps the alert silent.");
        d.put("rare drop sound", "Plays a pling when a rare drop alert shows. Off keeps the alert silent.");
        d.put("duplicate class sound", "Plays a pling with the duplicate class warning. Off keeps it silent.");
        d.put("dimensional slash sound", "Plays a pling when the Dimensional Slash alert shows. Off keeps the alert silent.");
        d.put("mask invincibility/proc sound", "Plays a pling when a mask's invincibility pops. Off by default.");
        d.put("mask invincibility/sound", "Which sound Proc Sound plays. Left click forward, right click back.");
        d.put("mask invincibility/pitch", "How high or low the proc sound plays; 1.0 is normal.");
        d.put("mask invincibility/test", "Plays the proc sound once with the sound, volume and pitch set here.");
        d.put("secret routes", "Draws a route through each room you stand in: your own waypoints from /route add where you have them, else the community route downloaded once a day. Never your Auto Routes. Works without Secret Waypoints.");
        d.put("shortbow auto clicker", "Cheat build: while you hold a shortbow and keep the use key down, sends a left click swing at a random pace inside the Delay range. Nothing is attacked or dug.");
        d.put("shortbow auto clicker/delay", "The time between two clicks, 67-333 ms. Every gap is a random time between the two ends; drag them together for a steady pace.");
        d.put("shortbow auto clicker/clicks per second", "Lowest and highest swings per second, 3-15; each click picks a new rate in between.");
    }
}
