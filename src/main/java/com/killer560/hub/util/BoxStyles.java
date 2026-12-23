package com.killer560.hub.util;

import com.google.gson.JsonObject;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The Box Style and Fill Opacity of every world box that has no style setting of its own, one entry per card, in one
 * file. Draw through {@link StyledBoxes}; the card shows {@code gui/tab/BoxStyleRows}. Defaults are the look each box
 * had before it had a choice. tools/box-style-check.py fails on a box draw that names no style.
 */
public final class BoxStyles {

    private static final List<Key> ALL = new ArrayList<>();

    public static final Key AP3_NODES = key("ap3-nodes", "Ap3Tab", BoxStyle.OUTLINE, 35);
    public static final Key ARROW_ALIGN = key("arrow-align", "ArrowAlignTab", BoxStyle.FILL, 100);
    public static final Key BLINK = key("blink", "BlinkTab", BoxStyle.FILL_OUTLINE, 18);
    public static final Key BLOOD_CAMP = key("blood-camp", "BloodCampTab", BoxStyle.OUTLINE, 35);
    public static final Key EGG_ESP = key("egg-esp", "ChocolateFactoryTab", BoxStyle.FILL_OUTLINE, 100);
    public static final Key EGG_GUESS = key("egg-guess", "ChocolateFactoryTab", BoxStyle.FILL_OUTLINE, 35);
    public static final Key SECRET_CLICKED = key("secret-clicked", "SecretClickedTab", BoxStyle.FILL_OUTLINE, 35);
    public static final Key WITHER_KING = key("wither-king-alerts", "DungeonAlertsTab", BoxStyle.OUTLINE, 35);
    public static final Key ICED_MOBS = key("iced-mobs", "IcedMobsTab", BoxStyle.OUTLINE, 35);
    public static final Key LAST_BREATH_HELPER = key("last-breath-helper", "LastBreathHelperTab", BoxStyle.FILL_OUTLINE, 30);
    public static final Key WITHER_AIM_SPOTS = key("wither-aim-spots", "WitherAimSpotsTab", BoxStyle.FILL_OUTLINE, 30);
    public static final Key STANDING_SPOTS = key("standing-spots", "StandingSpotsTab", BoxStyle.FILL_OUTLINE, 30);
    public static final Key I4_SOLVER = key("i4-solver", "I4SensorsTab", BoxStyle.FILL_OUTLINE, 100);
    public static final Key PATHFINDING = key("pathfinding", "PathfindingTab", BoxStyle.OUTLINE, 35);
    public static final Key SCORE_WARNINGS = key("score-warnings", "ScoreWarningTab", BoxStyle.FILL, 55);
    public static final Key STORAGE_SEARCH = key("storage-search", "StorageSearchTab", BoxStyle.FILL_OUTLINE, 100);
    public static final Key STUN_SPOTS = key("stun-spots", "ThornTab", BoxStyle.FILL_OUTLINE, 30);
    public static final Key CRUSH_TIMER = key("crush-timer", "TickTimersTab", BoxStyle.OUTLINE, 35);
    public static final Key TRAJECTORIES = key("trajectories", "TrajectoriesTab", BoxStyle.OUTLINE, 35);
    public static final Key KING_RELICS = key("king-relics", "RelicHelpersTab", BoxStyle.FILL_OUTLINE, 35);
    public static final Key WITHER_DRAGONS = key("wither-dragons", "WitherDragonsTab", BoxStyle.OUTLINE, 35);
    public static final Key WAYPOINT_ROUTES = key("waypoint-routes", "WaypointRoutesTab", BoxStyle.OUTLINE, 20);

    /** One card's box. {@code card}: the gui/tab class that shows its row; {@code defFill}: the fill opacity, in percent,
     *  the box had before it had a setting. */
    public static final class Key {
        public final String id;
        public final String card;
        public final BoxStyle defStyle;
        public final int defFill;
        BoxStyle style;
        int fill;
        public final int[] submitted = new int[2];

        Key(String id, String card, BoxStyle defStyle, int defFill) {
            this.id = id;
            this.card = card;
            this.defStyle = defStyle;
            this.defFill = defFill;
            this.style = defStyle;
            this.fill = defFill;
        }

        public BoxStyle style() {
            if (!loaded) load();
            return style;
        }

        public void setStyle(BoxStyle s) { style = s == null ? defStyle : s; }

        /** For a site that draws its own fill: true when the style fills (counted as one submitted fill). */
        public boolean drawsFill() {
            if (!style().fill()) return false;
            submitted[0]++;
            return true;
        }

        /** For a site that draws its own outline: true when the style outlines (counted as one submitted outline). */
        public boolean drawsOutline() {
            if (!style().outline()) return false;
            submitted[1]++;
            return true;
        }

        /** Fill opacity in percent. */
        public int fillOpacity() {
            if (!loaded) load();
            return fill;
        }

        public void setFillOpacity(int pct) { fill = Math.max(0, Math.min(100, pct)); }

        /** A fill alpha the draw site used before the setting, scaled by the player's Fill Opacity. */
        public float fillAlpha(float base) {
            int f = fillOpacity();
            return f == defFill ? base : Math.min(1f, defFill == 0 ? f / 100f : base * f / defFill);
        }
    }

    private static Key key(String id, String card, BoxStyle style, int fill) {
        Key k = new Key(id, card, style, fill);
        ALL.add(k);
        return k;
    }

    public static List<Key> all() { return Collections.unmodifiableList(ALL); }

    public static Key byId(String id) {
        for (Key k : ALL) if (k.id.equals(id)) return k;
        return null;
    }

    private static final Path FILE = ModPaths.config("killer560smod-boxstyles.json");
    private static boolean loaded;

    private BoxStyles() {
    }

    public static void load() {
        loaded = true;
        JsonObject obj = ConfigJson.read(FILE);
        for (Key k : ALL) {
            JsonObject o = obj == null ? null : ConfigJson.getObject(obj, k.id);
            if (o == null && obj != null && (k == LAST_BREATH_HELPER || k == WITHER_AIM_SPOTS || k == STANDING_SPOTS)) {
                o = ConfigJson.getObject(obj, "f7-spots"); // the card those three were
            }
            k.style = o == null ? k.defStyle : ConfigJson.getEnum(o, "style", BoxStyle.class, k.defStyle);
            k.fill = o == null ? k.defFill : Math.max(0, Math.min(100, ConfigJson.getInt(o, "fillOpacity", k.defFill)));
        }
    }

    public static void save() {
        JsonObject obj = new JsonObject();
        for (Key k : ALL) {
            if (k.style == k.defStyle && k.fill == k.defFill) continue;
            JsonObject o = new JsonObject();
            o.addProperty("style", k.style.name());
            o.addProperty("fillOpacity", k.fill);
            obj.add(k.id, o);
        }
        ConfigJson.write(FILE, obj);
    }
}
