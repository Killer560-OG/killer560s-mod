package com.killer560.hub.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Short names players type in the menu search that don't appear in any tab or setting label. The search
 *  box still shows what was typed; a tab shows if it matches the typed text OR any alias it expands to. */
public final class SearchAliases {
    private SearchAliases() {}

    // killer560 (2026-10-12): "etable" should find every Experimentation Table feature, and so should any start
    // of it ("eta", "etab") - not only the full word.
    // Map.ofEntries, not Map.of: Map.of stops at ten pairs, and the list reached ten on 2026-10-19.
    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("picture", "gif player"),
            Map.entry("data sharing", "share extra data"),
            Map.entry("share data", "share extra data"),
            Map.entry("map data", "share extra data"),
            Map.entry("telemetry", "share extra data"),
            Map.entry("delete my data", "share extra data"),
            Map.entry("auto m5", "auto livid"),
            Map.entry("autom5", "auto livid"),
            Map.entry("auto boss", "auto livid"),
            Map.entry("livid ice spray", "auto livid"),
            Map.entry("relic helpers", "relics"),
            Map.entry("sell before sort", "auto inventory sorter"),
            Map.entry("drop before sort", "auto inventory sorter"),
            Map.entry("glass doors", "clear wither doors"),
            Map.entry("glass door", "clear wither doors"),
            Map.entry("see through doors", "clear wither doors"),
            Map.entry("end node", "ender nodes"),
            Map.entry("obfuscate", "fingerprint scramble"),
            Map.entry("hide mods", "fingerprint scramble"),
            Map.entry("hide client", "fingerprint scramble"),
            Map.entry("spoof brand", "fingerprint scramble"),
            Map.entry("client brand", "fingerprint scramble"),
            Map.entry("vanilla brand", "fingerprint scramble"),
            Map.entry("anti fingerprint", "fingerprint scramble"),
            Map.entry("hide sensitivity", "fingerprint scramble"),
            Map.entry("privacy", "fingerprint scramble"),
            Map.entry("camera drift", "auto terminals"),
            Map.entry("node esp", "ender nodes"),
            Map.entry("ender nodes esp", "ender nodes"),
            Map.entry("node tracer", "ender nodes"),
            Map.entry("glowing block", "ender nodes"),
            Map.entry("plot teleport", "garden plot menu"),
            Map.entry("plottp", "garden plot menu"),
            Map.entry("png", "gif player"),
            Map.entry("aggro", "maxor aggro sphere"),
            Map.entry("agro", "maxor aggro sphere"),
            Map.entry("aggro sphere", "maxor aggro sphere"),
            Map.entry("maxor aggro", "maxor aggro sphere"),
            Map.entry("screenshot copy", "screenshots"),
            Map.entry("copy screenshot", "screenshots"),
            Map.entry("screenshot edit", "screenshots"),
            Map.entry("screenshot editor", "screenshots"),
            Map.entry("mark up", "screenshots"),
            Map.entry("crop screenshot", "screenshots"),
            Map.entry("edit screenshot", "screenshots"),
            Map.entry("annotate", "screenshots"),
            Map.entry("still image", "gif player"),
            Map.entry("etable", "experiment"),
            Map.entry("quick drop", "auto sell"),
            Map.entry("drop junk", "auto sell"),
            Map.entry("auto drop", "auto sell"),
            Map.entry("auto harp", "auto melody's harp"),
            Map.entry("perfect harp", "auto melody's harp"),
            Map.entry("repeat harp", "auto melody's harp"),
            Map.entry("harp leaderboard", "auto melody's harp"),
            Map.entry("restart harp", "auto melody's harp"),
            Map.entry("harp keybinds", "melody's harp helper"),
            Map.entry("harp gui scale", "melody's harp helper"),
            Map.entry("harp progress", "melody's harp helper"),
            Map.entry("time lost", "melody lost"),
            Map.entry("lost to melody", "melody lost"),
            // apmenu-1121: Auto Clear, Auto Secret, Dungeon Autopilot and Auto Blood Rush became Dungeons Autopilot.
            Map.entry("auto clear", "dungeons autopilot"),
            Map.entry("auto secret", "dungeons autopilot"),
            Map.entry("dungeon autopilot", "dungeons autopilot"),
            Map.entry("auto blood rush", "dungeons autopilot"),
            Map.entry("blood rush", "dungeons autopilot"),
            Map.entry("clear first", "dungeons autopilot"),
            // autopilot-menu-1126 renamed these rows.
            Map.entry("insta clear first", "dungeons autopilot"),
            Map.entry("puzzle wait", "dungeons autopilot"),
            // Renamed again: Leave Rooms Early and its toggles, Save Room Before Blood.
            Map.entry("tic tac toe gaps", "dungeons autopilot"),
            Map.entry("leave puzzle waits", "dungeons autopilot"),
            Map.entry("gaps", "dungeons autopilot"),
            Map.entry("secret room before blood", "dungeons autopilot"),
            Map.entry("inventory full", "dungeons autopilot"),
            Map.entry("full inventory", "dungeons autopilot"),
            // espname-1118: Dungeon ESP / Mob ESP became Dungeon Mob Highlight.
            Map.entry("dungeon esp", "dungeon mob highlight"),
            Map.entry("mob esp", "dungeon mob highlight"),
            Map.entry("cave in", "cold and time"),
            Map.entry("frozen corpse", "corpse locator"),
            Map.entry("ladder", "mineshaft waypoints"),
            Map.entry("thunder bottle", "bottle full alert"),
            Map.entry("thunder in a bottle", "bottle full alert"),
            Map.entry("storm bottle", "bottle full alert"),
            Map.entry("hurricane", "bottle full alert"),
            Map.entry("ore colors", "commission block colors"),
            Map.entry("commission ores", "commission block colors"),
            Map.entry("enchants missing", "missing enchants"),
            Map.entry("shift enchants", "missing enchants"),
            Map.entry("custom enchant colors", "enchants"),
            Map.entry("enchant colors", "enchants"),
            Map.entry("hide enchant descriptions", "enchants"),
            Map.entry("enchant lore", "enchants"),
            Map.entry("container value", "chest value"),
            Map.entry("storage value", "chest value"),
            Map.entry("chest worth", "chest value"),
            Map.entry("trade value", "trade total"),
            Map.entry("trade worth", "trade total"),
            Map.entry("trade price", "trade total"),
            Map.entry("recipe cost", "craft cost"),
            Map.entry("crafting cost", "craft cost"),
            // killer560 (2026-11-10): "the get sent to lobby thing" should come up for lobby / lobbied.
            Map.entry("lobby", "kick rejoin timer"),
            Map.entry("lobbied", "kick rejoin timer"),
            // cheatbugs-1109: renamed from Terminator Auto Clicker.
            Map.entry("terminator clicker", "shortbow auto clicker"),
            Map.entry("terminator auto", "shortbow auto clicker"),
            // featC-1108: other mods names for these.
            Map.entry("puzzle display", "puzzle hud"),
            Map.entry("puzzle timer", "puzzle hud"),
            Map.entry("rp", "reparty"),
            Map.entry("reinvite delay", "reinv delay"),
            Map.entry("vroom", "watcher helper"),
            // featG-1109: other mods names for these.
            Map.entry("carry", "carry tracker"),
            Map.entry("carries", "carry tracker"),
            Map.entry("carry counter", "carry tracker"),
            Map.entry("carry hud", "carry tracker"),
            Map.entry("carry alert", "carry tracker"),
            Map.entry("carry payments", "carry tracker"),
            Map.entry("paid back", "carry tracker"),
            Map.entry("watcher speed", "watcher helper"),
            // orderhelper-1109: renamed from Bazaar Order Helper.
            Map.entry("bazaar order helper", "order helper"),
            Map.entry("bz order helper", "order helper"),
            Map.entry("bazaar flip", "flipper"),
            Map.entry("bazaar flipper", "flipper"),
            Map.entry("bazaar advisor", "flipper"),
            Map.entry("bz flip", "flipper"),
            Map.entry("ah flip", "flipper"),
            Map.entry("ah flipper", "flipper"),
            Map.entry("ah advisor", "flipper"),
            Map.entry("auction flip", "flipper"),
            Map.entry("auction flipper", "flipper"),
            Map.entry("npc flip", "flipper"),
            Map.entry("secret triggerbot", "secret aura"),
            Map.entry("jungle pickaxe", "wrong armor alert"),
            // killer560 (2026-11-04): the built-in mod list is "essentially mod menu".
            Map.entry("mod menu", "mods screen"),
            Map.entry("modmenu", "mods screen"),
            Map.entry("mod list", "mods screen"),
            Map.entry("e table", "experiment"),
            Map.entry("exp table", "experiment"),
            // killer560 (2026-10-18): "make chat keybinds also pop up if I search something like chat commands" - the tab was
            // renamed from Command Shortcuts, so the old names find it too.
            Map.entry("chat in chest", "chat in menus"),
            Map.entry("inventory chat", "chat in menus"),
            Map.entry("chat command", "chat keybind"),
            Map.entry("command shortcut", "custom command"),
            Map.entry("command keybind", "chat keybind"),
            // killer560 (2026-10-18): "cf" should find the Chocolate Factory tab.
            Map.entry("cf", "chocolate factory"),
            // killer560 (2026-10-19): "make chocolate factory also show up if you search something like hoppity or egg".
            Map.entry("hoppity", "chocolate factory"),
            Map.entry("egg", "chocolate factory"),
            Map.entry("egglocator", "chocolate factory"),
            Map.entry("autocharge", "auto charge"),
            // drillfuel-1104: the Drill Fuel Bar card (Mining).
            Map.entry("fuel bar", "drill fuel"),
            // hideskillxp-1110: the Skill XP Text row in Health and Mana Bars.
            Map.entry("skill xp", "skill xp text"),
            Map.entry("xp popup", "skill xp text"),
            // killer560 (2026-11-01, to-do Doc "VIDEO BROWSER"): "make this show up if i search things like tictok or yt or
            // youtube or web or anything like that".
            Map.entry("tiktok", "video browser"),
            Map.entry("tictok", "video browser"),
            Map.entry("tik tok", "video browser"),
            Map.entry("yt", "video browser"),
            Map.entry("youtube", "video browser"),
            Map.entry("web", "video browser"),
            Map.entry("browser", "video browser"),
            Map.entry("reels", "video browser"),
            Map.entry("instagram", "video browser"),
            Map.entry("twitch", "video browser"),
            Map.entry("shorts", "video browser"),
            // killer560 (2026-11-02, "i keep searching for things we have and I cant find them"): words typed apart that
            // the menu writes as one, and the effects panel he asked to hide.
            Map.entry("trigger bot", "triggerbot"),
            Map.entry("free look", "freelook"),
            Map.entry("full bright", "fullbright"),
            Map.entry("night vision", "fullbright"),
            Map.entry("potion effect", "hide potion effects"),
            // pvstyle-1104: the Profile Viewer's Styles are named after NEU's and SkyBlockPV's viewers.
            Map.entry("neu", "profile viewer"),
            Map.entry("skyblockpv", "profile viewer"),
            Map.entry("skyblock pv", "profile viewer"),
            Map.entry("sbpv", "profile viewer"),
            Map.entry("pv style", "profile viewer"),
            Map.entry("pv theme", "profile viewer"),
            // README names (2026-11-02) that are not a card's name: the card they live in.
            Map.entry("community routes", "secret routes"),
            Map.entry("own routes", "secret routes"),
            Map.entry("goldor frenzy", "tick timers"),
            Map.entry("frenzy timer", "tick timers"),
            Map.entry("sweat mode", "mod & hud"),
            Map.entry("dungeon sim room filters", "sim settings"),
            Map.entry("dungeon sim f7 boss", "sim settings"),
            Map.entry("dungeon sim device practice", "sim settings"),
            Map.entry("dungeon sim weak-room drills", "sim settings"),
            Map.entry("dungeon sim blood camp", "sim settings"),
            Map.entry("dungeon sim real mob looks", "sim settings"),
            Map.entry("dungeon sim teleports", "sim settings"),
            Map.entry("dungeon sim terminal types", "sim settings"),
            Map.entry("dungeon sim room capture", "sim settings"),
            Map.entry("dungeon sim", "sim settings"),
            Map.entry("sim wardrobe", "sim settings"),
            Map.entry("cheat utilities", "secret aura"),
            // killer560 (2026-11-04) calls the Structure Scanner "the cheat map scanner".
            Map.entry("map scanner", "crystal hollows map"),
            Map.entry("wardrobe hotkeys", "wardrobe keybinds"),
            Map.entry("wardrobe swap", "wardrobe keybinds"),
            // minedeploy-1104 (killer560, 2026-11-04): the Deployables card answers the item names players type.
            Map.entry("lantern", "deployables"),
            Map.entry("deployable", "deployables"),
            Map.entry("power orb", "deployables"),
            Map.entry("orb", "deployables"),
            Map.entry("plasmaflux", "deployables"),
            Map.entry("flare", "deployables"),
            Map.entry("umberella", "deployables"),
            Map.entry("umbrella", "deployables"),
            Map.entry("will-o'-wisp", "deployables"),
            // colltrack-1104: the Collection Tracker card by its short names.
            Map.entry("coll tracker", "collection tracker"),
            Map.entry("colltracker", "collection tracker"),
            // Stream Safe card (streamsafe-1214; the Funny Map's row moved there) by the names he may type.
            Map.entry("streamer map", "stream safe"),
            Map.entry("hide funny map", "stream safe"),
            Map.entry("stream safe map", "stream safe"),
            Map.entry("screen share", "stream safe"),
            Map.entry("hide esp", "stream safe"),
            Map.entry("hide mage beam", "custom mage beam"),
            Map.entry("mage beam off", "custom mage beam"),
            // The Modules card of a picked jar.
            Map.entry("add modules", "add more modules"),
            Map.entry("more features", "add more modules"),
            Map.entry("add features", "add more modules"),
            Map.entry("change features", "add more modules"),
            Map.entry("remove features", "add more modules"));

    /** A typed prefix shorter than this only matches the alias when typed in full ("e" alone stays plain). */
    private static final int MIN_PREFIX = 2;

    /**
     * Whether {@code name} answers the typed {@code query} (killer560, 2026-10-18: "make copy chat also pop up in the search
     * bar when i search chat copy"): the query as it is typed, or, for a query of several words, every word somewhere in
     * the name in any order. "chat copy" finds Copy Chat; one word behaves exactly as a plain contains.
     */
    public static boolean nameMatches(String name, String query) {
        String n = name.toLowerCase(Locale.ROOT);
        String q = query.toLowerCase(Locale.ROOT).trim();
        if (q.isEmpty() || n.contains(q)) {
            return true;
        }
        String[] words = q.split("\\s+");
        if (words.length < 2) {
            return false;
        }
        for (String w : words) {
            if (!n.contains(w)) {
                return false;
            }
        }
        return true;
    }

    /** The typed query first, then each alias target the query names - in full, inside a longer query, or as
     *  the start of the alias word. */
    public static List<String> variants(String query) {
        List<String> out = new ArrayList<>();
        out.add(query);
        String q = query.toLowerCase(Locale.US).trim();
        if (q.isEmpty()) {
            return out;
        }
        addVariants(ALIASES, q, out);
        addVariants(com.killer560.hub.modules.Modules.aliases(), q, out);
        return out;
    }

    private static void addVariants(Map<String, String> aliases, String q, List<String> out) {
        for (Map.Entry<String, String> e : aliases.entrySet()) {
            String key = e.getKey();
            String target = null;
            if (q.contains(key)) {
                target = q.replace(key, e.getValue());
            } else if (q.length() >= MIN_PREFIX && key.startsWith(q)) {
                target = e.getValue();
            }
            if (target != null && !out.contains(target)) {
                out.add(target);
            }
        }
    }
}
