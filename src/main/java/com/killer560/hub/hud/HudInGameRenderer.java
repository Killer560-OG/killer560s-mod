package com.killer560.hub.hud;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

import java.util.List;
import java.util.Set;
import com.killer560.hub.compat.McCompat;

/**
 * Draws, through Fabric's HUD API at their HUD-editor position and scale, the {@link HudElement}s that have no in-game
 * draw path of their own. Each element's own render() gates on its feature being on, so drawing every frame is safe.
 */
public final class HudInGameRenderer {

    // A Set because it is probed once per registered element per frame.
    private static final Set<String> UNDRAWN_ELEMENT_IDS = Set.of(
            "tick_timers", "mineshaft_hud", "split_timers", "quiver_display", "arrow_poison", "livid_invuln_timer",
            "mask_invincibility", "simonsays_party_progress", "live_map", "real_time", "score_calculator",
            "wither_dragon_timers", "king_relic_timer",
            "ability_cooldowns", "lag_display", "speed_meter",
            "blessings", "room_drill_timer", "melody_lost", "chat_channel", "puzzle_hud", "maxor_crystals", "milestone",
            "advanced_position",
            "spotify_hud", "mapcycler",
            "blink",
            "bottle_full_alert", "runebook_rarity_alert",
            "boss_health",
            "p3_status",
            "croesus_chests", "carry_tracker",
            "quiz_timer",
            "mining_commissions", "mining_ability_ready", "mining_ability_timer", "mining_fiesta_flask",
            "mining_powder_ghast",
            "mining_treasure_chest", "mining_powder_tracker",
            "armor_hud", "mining_wrong_armor", "mining_jungle_pick",
            "mining_ch_map",
            "collection_tracker",
            "room_name",
            "blood_rush_splits", "room_times",
            "qol_pickup_log", "reminders");

    /** Elements that make sense off SkyBlock (clock, music, performance, position, chat channel, armor, pickups); every other element in this layer draws only on SkyBlock / p3sim. */
    private static final Set<String> ANYWHERE_IDS = Set.of("real_time", "spotify_hud", "lag_display", "advanced_position",
            "blink", "chat_channel", "armor_hud", "qol_pickup_log");

    private HudInGameRenderer() {
    }

    /** Call once, after every feature has registered its HUD elements. */
    public static void register() {
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("killer560smod", "hud_elements_in_game"),
                (graphics, deltaTracker) -> draw(graphics));
        // Health and Mana Bars get their own layer in the Gui pass so they draw behind an open screen like vanilla's
        // hearts, under its dim. Fabric's addLast layers come after SUBTITLES, which an open screen defers past the dim.
        // Attached to MISC_OVERLAYS, not the XP level, which is skipped in creative and for modes without experience.
        HudElementRegistry.attachElementAfter(VanillaHudElements.MISC_OVERLAYS,
                Identifier.fromNamespaceAndPath("killer560smod", "stat_readouts"), (graphics, deltaTracker) -> drawStats(graphics));
    }

    /** Whether this mod's in-game HUD may draw at all now (the HUD editor previews every element itself). */
    private static boolean hudAllowed(Minecraft client) {
        return client.player != null && !McCompat.hudHidden(client) && !HudVisibility.editorOpen()
                && com.killer560.hub.util.SkyblockGate.allows();
    }

    private static void drawStats(GuiGraphicsExtractor graphics) {
        Minecraft client = Minecraft.getInstance();
        // Before the gate: a frame that draws no readout must not leave last frame's boxes for the held-item name.
        StatsHud.get().beginFrame();
        // Every readout returns at once while Health and Mana Bars is off, but drawAt still built the whole StatLayout per frame.
        if (!hudAllowed(client) || !com.killer560.hub.util.SkyblockGate.isOnSkyblock() || !StatsHud.get().enabled()) {
            return;
        }
        // Health and Mana Bars' Predefined layout reads values and vanilla rows that change between frames.
        StatsHud.get().newFrame();
        List<HudElement> elements = statList();
        HudTextCache.begin();
        try {
            for (int i = 0; i < elements.size(); i++) {
                com.killer560.hub.hud.HudElementRegistry.drawAt(graphics, elements.get(i));
            }
        } finally {
            HudTextCache.end();
        }
    }

    private static void draw(GuiGraphicsExtractor graphics) {
        Minecraft client = Minecraft.getInstance();
        // Skyblock Only: none of these draw outside Skyblock / p3sim. One menu gate here instead of "screen != null" in
        // every element, so chat never hides them and the HUD editor (which draws each element itself) gets no second copy.
        if (!hudAllowed(client) || HudVisibility.menuOpen()) {
            return;
        }
        // Past every gate that can stop this mod's HUD: the "HUD is live" heartbeat the editor's grace window uses
        // (see HudSeen#markHudFrame). Once per frame.
        HudSeen.markHudFrame();
        drawList();
        List<HudElement> elements = com.killer560.hub.util.SkyblockGate.isOnSkyblock() ? drawList : anywhereList;
        List<HudElement> on = switchedOn(elements);
        HudTextCache.begin(); // these elements' String lines keep their visual order between frames
        try {
            for (int i = 0; i < on.size(); i++) {
                com.killer560.hub.hud.HudElementRegistry.drawAt(graphics, on.get(i));
            }
        } finally {
            HudTextCache.end();
        }
    }

    /** Server-tick countdown elements that stay on top of the Spirit Leap menu: Tick Timers, Mask Invincibility, Livid
     *  invulnerability, King Relics, Maxor crystals, Split Timers' readout and the Performance HUD. */
    private static final Set<String> OVER_LEAP_IDS = Set.of("tick_timers", "mask_invincibility", "livid_invuln_timer",
            "king_relic_timer", "maxor_crystals", "split_timers", "lag_display");
    private static List<HudElement> overLeapList = List.of();
    private static int overLeapVersion = -1;

    /** Draws one element at its HUD position over an open menu (Melody's Harp progress), from that screen's afterExtract. */
    public static void drawOver(GuiGraphicsExtractor graphics, HudElement element) {
        if (!hudAllowed(Minecraft.getInstance()) || !com.killer560.hub.hud.HudElementRegistry.isEnabledInSettings(element)) {
            return;
        }
        HudTextCache.begin();
        HudVisibility.overScreen = true;
        try {
            com.killer560.hub.hud.HudElementRegistry.drawAt(graphics, element);
        } finally {
            HudVisibility.overScreen = false;
            HudTextCache.end();
        }
    }

    /** Draws {@link #OVER_LEAP_IDS} at their usual HUD position, from the leap menu's own afterExtract (the HUD layer sits
     *  under a screen's dim). Same gates as {@link #draw} except the open-menu one. */
    public static void drawOverScreen(GuiGraphicsExtractor graphics) {
        if (!hudAllowed(Minecraft.getInstance())) {
            return;
        }
        int version = com.killer560.hub.hud.HudElementRegistry.version();
        if (version != overLeapVersion) {
            List<HudElement> out = new java.util.ArrayList<>();
            for (HudElement element : com.killer560.hub.hud.HudElementRegistry.all()) {
                if (OVER_LEAP_IDS.contains(element.id())) {
                    out.add(element);
                }
            }
            overLeapList = out;
            overLeapVersion = version;
        }
        HudTextCache.begin();
        HudVisibility.overScreen = true;
        try {
            for (int i = 0; i < overLeapList.size(); i++) {
                HudElement element = overLeapList.get(i);
                if (com.killer560.hub.hud.HudElementRegistry.isEnabledInSettings(element)) {
                    com.killer560.hub.hud.HudElementRegistry.drawAt(graphics, element);
                }
            }
        } finally {
            HudVisibility.overScreen = false;
            HudTextCache.end();
        }
    }

    /** Elements of {@code from} whose switch is on, re-read once a tick (asking ~50 elements every frame was most of
     *  this layer's own cost); a switched-off element is skipped before drawAt resolves its position and pose. */
    private static List<HudElement> switchedOn(List<HudElement> from) {
        long now = System.nanoTime();
        if (from != onFrom || now - onCheckedNs > 50_000_000L) {
            onList.clear();
            for (int i = 0; i < from.size(); i++) {
                if (com.killer560.hub.hud.HudElementRegistry.isEnabledInSettings(from.get(i))) {
                    onList.add(from.get(i));
                }
            }
            onFrom = from;
            onCheckedNs = now;
        }
        return onList;
    }

    private static final List<HudElement> onList = new java.util.ArrayList<>();
    private static List<HudElement> onFrom;
    private static long onCheckedNs;

    private static List<HudElement> drawList = List.of();
    private static List<HudElement> anywhereList = List.of();
    private static int drawListVersion = -1;

    /** The registered elements this layer draws, in registry order; recomputed only when the registry changes (ids never change). */
    private static List<HudElement> drawList() {
        int version = com.killer560.hub.hud.HudElementRegistry.version();
        if (version != drawListVersion) {
            List<HudElement> out = new java.util.ArrayList<>();
            List<HudElement> anywhere = new java.util.ArrayList<>();
            List<HudElement> stats = new java.util.ArrayList<>();
            for (HudElement element : com.killer560.hub.hud.HudElementRegistry.all()) {
                if (UNDRAWN_ELEMENT_IDS.contains(element.id())) {
                    out.add(element);
                    if (ANYWHERE_IDS.contains(element.id())) {
                        anywhere.add(element);
                    }
                } else if (StatsHud.get().isStatElementId(element.id())) {
                    // Stat Bars' bars and readouts, by prefix: drawn by their own layer (drawStats).
                    stats.add(element);
                }
            }
            drawList = out;
            anywhereList = anywhere;
            statList = stats;
            drawListVersion = version;
        }
        return drawList;
    }

    private static List<HudElement> statList = List.of();

    private static List<HudElement> statList() {
        drawList(); // refreshes both lists when the registry changed
        return statList;
    }
}
