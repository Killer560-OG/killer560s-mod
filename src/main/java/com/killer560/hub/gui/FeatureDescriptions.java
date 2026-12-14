package com.killer560.hub.gui;

import com.killer560.hub.gui.tab.BaseTab;

import java.util.HashMap;
import java.util.Map;

/**
 * Card descriptions for the feature tabs whose master toggle has no tooltip to borrow (or that have no master toggle),
 * keyed by the tab class's simple name. One short line each, read off the feature's own code; see {@link FeatureCards}.
 */
final class FeatureDescriptions {

    private FeatureDescriptions() {
    }

    private static final Map<String, String> BY_TAB = new HashMap<>();

    static {
        // Filled from the feature sources: only tabs whose master toggle has no tooltip, or
        // that have no master toggle at all.
        BY_TAB.put("HomeMainTab", "Update notice, Skyblock Only, the Edit HUD key, HUD Scale, Auto Scale and the HUD editor's snapping.");
        BY_TAB.put("WitherDoorsTab", "Highlights the wither, blood and fairy doors your dungeon map shows, green once you hold a key.");
        BY_TAB.put("SimSettingsTab", "Dungeon Sim settings: Dungeon Breaker charges each secret gives back, Spawn Starred Mobs, and the Next Room and Previous Room keys for route practice.");
        BY_TAB.put("AutoArrowAlignTab", "Trigger Bot and Aura for the Arrow Align device.");
        BY_TAB.put("AutoSimonSaysTab", "Trigger Bot, Auto Start and Auto Solve for the Simon Says device.");
        BY_TAB.put("HidePlayersTab", "Stops other players rendering: past a distance, in a dungeon, in the boss room or in chosen boss phases.");
        BY_TAB.put("DvdTab", "Bouncing DVD-screensaver boxes of text or a GIF on your screen; several at once.");
        BY_TAB.put("CosmeticsTab", "Your custom name, player size and held-item look, and the global cosmetics switch.");
        BY_TAB.put("WindowLayoutTab", "Tiles several Minecraft windows side by side on one monitor.");
        BY_TAB.put("AutoExperimentsTab", "Plays the Experimentation Table: opens the games, solves them, claims the rewards.");
        BY_TAB.put("ProfilesTab", "Save, switch and share whole sets of settings.");
        // Tabs of several independent switches (no master one, so their first toggle's tooltip would describe only it).
        BY_TAB.put("DungeonAlertsTab", "Titles and sounds for a Shadow Assassin, a room cleared and its secrets done.");
        BY_TAB.put("MaxorTab", "F7/M7 Maxor crystals: highlights, place and respawn timers, unplaced-crystal alert.");
        BY_TAB.put("MaxorAggroSphereTab", "F7/M7 Phase 1: a see-through sphere around Maxor out to the player he aggros.");
        BY_TAB.put("P3StatusTab", "F7/M7 Phase 3: each terminal, device, lever and gate done or not, who is at each, and short progress titles.");
        BY_TAB.put("P3NavTab", "F7/M7 Phase 3: highlights the next gate, the terminals and the devices.");
        BY_TAB.put("F7SpotsTab", "Your saved F7/M7 walk-to waypoints and aim spots in the boss arena.");
        BY_TAB.put("ObjectHiderTab", "Hides fire, fog, particles, falling blocks and other screen and world clutter.");
        BY_TAB.put("DisplayOptionsTab", "Borderless fullscreen, the themed main menu and Fullbright.");
        BY_TAB.put("PackDisablerTab", "SkyBlock items drawn with their pre-resource-pack look.");
        BY_TAB.put("ThornTab", "F4/M4 Thorn: Spirit Bear HUD and ESP, stun spots and overkill messages.");
        // Tabs whose card switch stands for several independent features (see MasterSwitch).
        BY_TAB.put("DungeonQueueTab", "Re-queues the dungeon after a run, and the Party Finder overlay: joinable highlight, counts, stats.");
        BY_TAB.put("AutoAcceptInvitesTab", "Accepts a party invite while you are not in a party: every invite, or only one from the party you just left.");
        BY_TAB.put("CustomPartyFinderTab", "Our own party finder for Dungeons, Diana and Fishing: list a party, ask to join one, and the leader's invite is accepted for you.");
        BY_TAB.put("AutoDebuffTab", "Cheat: debuffs your dragon in M7 Phase 5.");
        BY_TAB.put("WitherDragonsTab", "F7/M7 dragon phase: spawn timers, priority, boxes and health.");
        BY_TAB.put("RelicHelpersTab", "M7 Phase 5 relics: spawn countdown, your cauldron highlighted, placement times and who carried each.");
        BY_TAB.put("MobEspTab", "Boxes or glow on starred mobs, bats and the wither bosses.");
        BY_TAB.put("LeapMenuTab", "A custom leap menu with player heads and class colors, and a message sent when you leap.");
        BY_TAB.put("CroesusTab", "Chest profit in Croesus, a profit logger for claimed chests, and hiding opened runs.");
        BY_TAB.put("ExperimentsTab", "Solves the Experimentation Table games.");
        BY_TAB.put("ProfitTrackerTab", "Opens /profit: the profit of your Experimentation Table sessions, Dungeon Profit, Bazaar Flipper and more, for this account or all of them.");
        BY_TAB.put("InventoryThemeTab", "Re-skins the chest and inventory screens and the hotbar in the menu theme.");
        BY_TAB.put("HidePotionEffectsTab", "Hides the potion effects panel beside your inventory, and the effect icons in the HUD's top right.");
        BY_TAB.put("AutoBloodCampTab", "Cheat build: Trigger Bot and Aura for the Blood Camp mobs.");
        BY_TAB.put("AutoTerminalTab", "Cheat build: clicks Floor 7 terminals for you, and Hover Terminals clicks the one you point at.");
        BY_TAB.put("InteractiveMapTab", "Cheat build: the full-screen map that paths to a room.");
        BY_TAB.put("I4SensorsTab", "Sharp Shooter (i4): the i4 solver.");
        BY_TAB.put("AutoI4Tab", "Auto i4 and I4 Leap for the i4 device.");
    }

    static String get(BaseTab tab) {
        return BY_TAB.get(tab.getClass().getSimpleName());
    }

    /** Every tab id with a fixed description (read by the testkit). */
    static Map<String, String> all() {
        return java.util.Collections.unmodifiableMap(BY_TAB);
    }
}
