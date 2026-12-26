package com.killer560.hub.gui;

import java.util.Map;

/** The text of {@link CardBlurbs}, one line per tab (killer560, 2026-10-15). Keep each short: testkit 1060 measures them. */
final class CardBlurbsData {

    private CardBlurbsData() {
    }

    static void register(Map<String, String> d) {
        d.put("SecretClickedTab", "Boxes clicked secrets; mutes.");
        d.put("SecretTab", "Secret sound, boxes and HUD.");
        d.put("MenuThemeTab", "Colors and font of the mod menu.");
        // doc-rng-1101 and doc-mining-1101 cards: their tooltips were cut to fit (testkit 1060, uifix-1102).
        // staging-mining-3 cards (2026-11-04).
        d.put("FingerprintScrambleTab", "Shows servers a plain vanilla game.");
        d.put("ShareExtraDataTab", "Sends anonymous data we ask for.");
        d.put("HomeMainTab", "Update notice, HUD keys and scale.");
        d.put("DiscordRpcTab", "Shows the mod on Discord.");
        d.put("AutoUpdateTab", "Installs new mod versions.");
        d.put("ModulesTab", "The features in this build. Add more here.");
        d.put("BanReportTab", "Opt-in: reports a Hypixel ban to staff.");
        d.put("CrashReportTab", "Opt-in crash reports.");
        d.put("DiscordLinkTab", "Link your Discord account.");
        d.put("ShareToWebsiteTab", "Your run stats on the website.");
        d.put("CarryTrackerTab", "Carry runs and payments.");
        d.put("BloodCampTab", "Predicts where blood mobs land.");
        d.put("CroesusTab", "Croesus chest profit and logging.");
        d.put("CustomMageBeamTab", "One clean Mage beam.");
        d.put("ClearWitherDoorsTab", "Wither doors show as glass.");
        d.put("DungeonItemHighlighterTab", "Marks cheap gear to salvage.");
        d.put("MaskInvincibilityTab", "Mask and Phoenix timers.");
        d.put("InteropTab", "Shares run info in party.");
        d.put("EtherwarpTab", "Boxes for /ew waypoints.");
        d.put("AutoSuperboomTab", "Booms cracked walls.");
        d.put("SecretSoundTab", "Sound on each secret.");
        d.put("SecretWaypointsTab", "Boxes on room secrets.");
        d.put("SecretRoutesTab", "Routes to each secret.");
        d.put("DungeonInfoTab", "Secrets found in this room.");
        d.put("I4SensorsTab", "Highlights the i4 blocks you hit.");
        d.put("AutoI4Tab", "Shoots the i4 device and leaps after it.");
        d.put("SimSettingsTab", "Sim charges, mobs, room keys.");
        d.put("TerminalSolverTab", "Solves and eases terminals.");
        d.put("AutoBloodCampTab", "Auto attacks for Blood Camp.");
        d.put("AutoCroesusTab", "Claims profitable chests.");
        d.put("AutoDialogueTab", "Skips NPC dialogue.");
        d.put("DoorHelpersTab", "Opens doors on keys.");
        d.put("AutoMaskTab", "Swaps masks and Phoenix.");
        d.put("AutoRoutesTab", "Records and replays room routes.");
        d.put("AutoTerminalTab", "Clicks terminals for you.");
        d.put("AutoTrapTab", "Plays your trap-room routes.");
        d.put("BreakerAuraTab", "Breaks picked boss blocks.");
        d.put("DungeonBreakerTab", "Breaker secret guard.");
        d.put("FastLeapTab", "Leaps without the menu.");
        d.put("GoldorTriggerbotTab", "Clicks wither bosses on aim.");
        d.put("MaskKeybindsTab", "Key equips a mask in /stats.");
        d.put("DioriteGlassTab", "Storm's diorite pillars as glass.");
        d.put("InteractiveMapTab", "Full-screen map pathing.");
        d.put("FullBlockTab", "Bigger click boxes for secrets.");
        d.put("LeftClickSecretsTab", "Left click opens a secret.");
        d.put("SecretAuraTab", "Clicks nearby secrets for you.");
        d.put("TerminalTriggerbotTab", "Opens the aimed terminal.");
        d.put("DisplayOptionsTab", "Borderless, main menu, Fullbright.");
        d.put("ExperimentsTab", "Solves Experiments.");
        d.put("ProfitTrackerTab", "What your trackers earned.");
        d.put("PathfindingTab", "Waypoints and a route to missing souls.");
        d.put("TerminatorClickerTab", "Auto-clicks any shortbow.");
        d.put("AutoExperimentsTab", "Plays Experiments.");
        d.put("AutoFairySoulsTab", "Walks to and clicks every soul.");
        d.put("ProfilesTab", "Save, switch and share settings.");
        // Two-line card names leave two short lines (testkit 1060, 2026-10-22: these four were cut mid-sentence).
        d.put("StreamerModeTab", "/streamer hides cheat parts.");
        d.put("StreamSafeTab", "Hide highlights from screen capture.");
    }
}
