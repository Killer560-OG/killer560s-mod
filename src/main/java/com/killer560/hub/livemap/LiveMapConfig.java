package com.killer560.hub.livemap;

import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.BoolFields;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted Dungeon Map + Interactive Map settings, see {@link LiveMapFeature} and {@link InteractiveMapFeature}.
 *  Everything new ships disabled / unbound.
 *  <p>
 *  The whole Interactive Map is cheat-build only (it etherwarps to a room and starts its secret route); Auto Blood Rush,
 *  which only runs from that screen, is cheat-gated too. The HUD Dungeon Map stays legit and on the legit jar paints only
 *  what the vanilla map item has revealed (see {@link MapPainter}).
 *  <p>
 *  Teleport Pathing has no on/off of its own: {@link #isInteractiveMapEnabled()} is the only gate its settings need. */
public final class LiveMapConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-livemap.json");

    private static LiveMapConfig instance;

    private boolean enabled = false;
    private boolean showTeammates = true;
    /** Teammates' names by their markers on this map while he holds a Spirit Leap or Infinileap. */
    private boolean leapNames = false;
    private boolean classRecolorTeammates = true;
    /** Dim/mark a room or door PartyRoomIntel reported but this client has not scanned. Default ON: it only adds what a teammate's own mod shared. */
    private boolean markReportedRooms = true;
    /** Both maps draw each player as their skin's face (with an orbiting heading tick) instead of the arrow; an unknown skin
     *  falls back to the arrow. Default ON. Saved under a NEW key so an ancient config with the removed {@code playerHeads}
     *  option cannot switch it on by itself. */
    private boolean playerHeads = true;
    /** With Player Heads on, only his own marker is a head; teammates keep the arrow. */
    private boolean onlyMyHead = false;
    /** Pixels per 16-unit room. The map is 116 units square (6 rooms + 5 gaps), so the HUD map is {@code 116 * roomPx / 16} pixels wide, see {@link MapPainter}. */
    private int roomPx = 16;
    /** The label style for both maps, 1..4 (an index of {@link #ROOM_LABEL_NAMES}); both tabs' Room Labels rows write it,
     *  and the switch is {@link #roomLabelsOn}. */
    private int roomLabels = 1;
    private boolean roomLabelsOn = true;

    // ---- shared map appearance (HUD + interactive map) ----
    // Defaults are the real dungeon map's own colors (see MapPainter).
    private boolean colourByType = true;
    /** Undiscovered rooms are this much darker than their color. Default 0: the gray "?" room is exactly 65,65,65 and an unopened Funny Map room its {@code darker().darker()} (see {@link MapPainter#unexploredFill}). */
    public static final float DEFAULT_DARKEN_UNOPENED = 0f;
    private float darkenUnopened = DEFAULT_DARKEN_UNOPENED;
    /** A faint white wash (255, 255, 255, 50) with a 1px white border; {@link #migrateNoammLook} moves a file still holding the old 60% black and orange border. */
    public static final int DEFAULT_MAP_BACKGROUND = 0x32FFFFFF;
    public static final int DEFAULT_MAP_BORDER = 0xFFFFFFFF;
    private static final int OLD_MAP_BACKGROUND = 0x99000000;
    private static final int OLD_MAP_BORDER = 0xFFCC6600;
    private int mapBackground = DEFAULT_MAP_BACKGROUND;
    private int mapBorderColor = DEFAULT_MAP_BORDER;
    /** Off: Hypixel's own marks (read off the map item, see {@link MapMarks}). On: {@link #checkmarkSource}. */
    private boolean customCheckmarks = false;
    /** With Custom Checkmark Sprite on: 0 the mod's own sprites, 1 his own PNGs ({@link MapMarks}). */
    private int checkmarkSource = 0;

    // ---- the cheat build's Funny Map (scans for rooms; Show Mimic Room and its recolor live here) ----
    private boolean funnyMap = false;
    /** Default OFF; the key is new because the old one saved ON for everyone. */
    private boolean showMimicRoom = false;
    /** Stream Safe (cheat): the game window draws the normal map, the Funny Map goes to a capture-excluded overlay window only he sees (StreamSafeMap). */
    private boolean streamSafe = false;
    /** Blended over the mimic room's own color at this color's alpha; 0x33 = the 20% red. */
    private int mimicColor = 0x33FF0000;

    // ---- map themes (see MapThemes): Real Map, NoammAddons, Odin, Devonian, Custom. Map colors are the active
    // theme's palette; only Custom's are his, as named schemes edited in MapSchemeEditorScreen. ----
    private MapThemes.Theme mapTheme = MapThemes.Theme.REAL;
    private final java.util.List<MapThemes.Scheme> schemes = new java.util.ArrayList<>();
    private int activeScheme = 0;

    // ---- Interactive map (the reference InteractiveMap visuals + the reference icon options) ----
    private boolean interactiveMapEnabled = false;
    private int openKeyCode = -1;
    /** The reference "Close on": false = Release, true = Repress. */
    private boolean closeOnRepress = false;
    /** The reference "Map scale" 1..10 (default 5). */
    private float mapScale = 5f;
    /** The reference "Font scale" 0.5..3. */
    private float fontScale = 1f;
    /** On by default: the reference draws every room name and secret count with a shadow. */
    private boolean textShadow = true;
    /** The double amber outline round a locked wither door. OFF by default. */
    private boolean witherDoorOutline = false;
    /** The outline's color and thickness in rings of 1 px; the defaults are the mod's amber, two rings. */
    public static final int DEFAULT_WITHER_DOOR_OUTLINE_COLOR = 0xFFFFAA00;
    public static final int DEFAULT_WITHER_DOOR_OUTLINE_THICKNESS = 2;
    public static final int MIN_WITHER_DOOR_OUTLINE_THICKNESS = 1;
    public static final int MAX_WITHER_DOOR_OUTLINE_THICKNESS = 4;
    private int witherDoorOutlineColor = DEFAULT_WITHER_DOOR_OUTLINE_COLOR;
    private int witherDoorOutlineThickness = DEFAULT_WITHER_DOOR_OUTLINE_THICKNESS;
    /** Whether the Interactive Map's side panel shows the full Controls list or just its one-line hint. Collapsed by default. */
    private boolean mapControlsExpanded = false;
    private boolean classBorderColour = false;
    /** 0 Off, 1 Holding Leap, 2 Always. */
    private int playerNames = 0;
    private float iconScale = 1f;
    /** The Interactive Map legend's readout of what {@code ScoreCalculatorFeature} tracks (bat, mimic, prince, S+ secrets). Default ON: it only adds information. */
    private boolean showExtraInfo = true;

    // ---- Teleport pathing / automation (cheat) ----
    // No separate on/off: these run whenever Interactive Map itself (isInteractiveMapEnabled()) is on.
    private int startKeyCode = -1;
    private int lockedDoorKeyCode = -1;
    /** A separate bind that does what the double press does (path to the room's Auto Routes START node, then run its secrets) on one press. Unbound by default. */
    private int goSecretKeyCode = -1;
    private boolean faceDoorOnArrival = false;
    /** Keep chunks loaded: on by default. */
    private boolean keepChunksLoaded = true;
    /** The reference PathSettings defaults. */
    private float yawStep = 6f;
    private float pitchStep = 7f;
    private double hWeight = 6.7;
    private int timeoutMs = 670;
    /** Client ticks from one etherwarp hop to the next; 1 = a hop every tick. */
    private int etherwarpTickGap = 1;
    public static final int MIN_ETHERWARP_TICK_GAP = 1;
    public static final int MAX_ETHERWARP_TICK_GAP = 10;
    /** A small circle at each etherwarp spot and a line between them. Off by default. */
    private boolean showEtherwarpPath = false;
    /** A press on another room (or door) while a path runs cancels it and re-plans: otherwise the press is swallowed, since
     *  {@code ClearExecutor.etherPath} refuses a second search in flight and a path planned from a spot you warped away from
     *  can never execute ({@code ClearNode.inside} wants you within 0.32 blocks of its first hop). */
    private boolean mapRetargetMidPath = true;
    /** A second press on the same room inside {@link #mapDoublePressMs} goes to that room's Auto Routes START node instead of its own standing spot. */
    private boolean mapDoublePressStartNode = true;
    /** How long after a map press a second press on the same room still counts as a double press. */
    private int mapDoublePressMs = 400;

    // ---- Auto Blood Rush (cheat) ----
    private boolean bloodRushEnabled = false;
    private int bloodRushKeyCode = -1;
    private int bloodRushDoorTimeoutSec = 15;

    private LiveMapConfig() {
    }

    public static LiveMapConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    /** The plain on/off settings: key, default, and how to read and write the field. */
    private static final BoolFields<LiveMapConfig> BOOLS = new BoolFields<LiveMapConfig>()
            .add("enabled", false, c -> c.enabled, (c, v) -> c.enabled = v)
            .add("showTeammates", true, c -> c.showTeammates, (c, v) -> c.showTeammates = v)
            .add("leapNames", false, c -> c.leapNames, (c, v) -> c.leapNames = v)
            .add("classRecolorTeammates", true, c -> c.classRecolorTeammates, (c, v) -> c.classRecolorTeammates = v)
            .add("markReportedRooms", true, c -> c.markReportedRooms, (c, v) -> c.markReportedRooms = v)
            .add("colourByType", true, c -> c.colourByType, (c, v) -> c.colourByType = v)
            .add("customCheckmarks", false, c -> c.customCheckmarks, (c, v) -> c.customCheckmarks = v)
            .add("funnyMap", false, c -> c.funnyMap, (c, v) -> c.funnyMap = v)
            .add("showMimicRoomOptIn", false, c -> c.showMimicRoom, (c, v) -> c.showMimicRoom = v)
            .add("streamSafe", false, c -> c.streamSafe, (c, v) -> c.streamSafe = v)
            .add("interactiveMapEnabled", false, c -> c.interactiveMapEnabled, (c, v) -> c.interactiveMapEnabled = v)
            .add("closeOnRepress", false, c -> c.closeOnRepress, (c, v) -> c.closeOnRepress = v)
            .add("textShadow", true, c -> c.textShadow, (c, v) -> c.textShadow = v)
            .add("witherDoorOutline", false, c -> c.witherDoorOutline, (c, v) -> c.witherDoorOutline = v)
            .add("mapControlsExpanded", false, c -> c.mapControlsExpanded, (c, v) -> c.mapControlsExpanded = v)
            .add("classBorderColour", false, c -> c.classBorderColour, (c, v) -> c.classBorderColour = v)
            .add("showExtraInfo", true, c -> c.showExtraInfo, (c, v) -> c.showExtraInfo = v)
            .add("faceDoorOnArrival", false, c -> c.faceDoorOnArrival, (c, v) -> c.faceDoorOnArrival = v)
            .add("showEtherwarpPath", false, c -> c.showEtherwarpPath, (c, v) -> c.showEtherwarpPath = v)
            .add("mapRetargetMidPath", true, c -> c.mapRetargetMidPath, (c, v) -> c.mapRetargetMidPath = v)
            .add("mapDoublePressStartNode", true, c -> c.mapDoublePressStartNode, (c, v) -> c.mapDoublePressStartNode = v)
            .add("bloodRushEnabled", false, c -> c.bloodRushEnabled, (c, v) -> c.bloodRushEnabled = v);

    public static void load() {
        LiveMapConfig cfg = new LiveMapConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            BOOLS.load(cfg, obj);
            cfg.playerHeads = ConfigJson.getBool(obj, "playerHeadMarkers", true);
            cfg.onlyMyHead = ConfigJson.getBool(obj, "onlyMyHead", false);
            // Migration: the old uniform "cellSize" was one grid step; a room is now two, so keep roughly the map size.
            cfg.setRoomPx(ConfigJson.getInt(obj, "roomPx", ConfigJson.getInt(obj, "cellSize", 8) * 2));
            // A file from the selector era stored 0 for Off: that is the switch off now, the style back at its default.
            int savedLabels = ConfigJson.getInt(obj, "roomLabels", 1);
            cfg.setRoomLabels(savedLabels == 0 ? 1 : savedLabels);
            cfg.roomLabelsOn = ConfigJson.getBool(obj, "roomLabelsOn", savedLabels != 0);

            cfg.setDarkenUnopened(ConfigJson.getFloat(obj, "darkenUnopened", DEFAULT_DARKEN_UNOPENED));
            // Migration, once: a file saved with an OLD default (0.4, 0.15, 0.05) never picks up the new one (a saved key wins),
            // so exactly an old default is taken as never chosen; anything else he set stays.
            boolean firstDone = ConfigJson.getBool(obj, "darkenUnopenedDefault1019", false);
            if (!ConfigJson.getBool(obj, "darkenUnopenedNoamm1019", false)
                    && ((!firstDone && (Math.abs(cfg.darkenUnopened - 0.4f) < 1e-4f
                            || Math.abs(cfg.darkenUnopened - 0.15f) < 1e-4f))
                        || Math.abs(cfg.darkenUnopened - 0.05f) < 1e-4f)) {
                cfg.darkenUnopened = DEFAULT_DARKEN_UNOPENED;
            }
            // "hatchUnexplored" (Stripe Unexplored) is gone; a saved value is ignored.
            cfg.mapBackground = ConfigJson.getInt(obj, "mapBackground", DEFAULT_MAP_BACKGROUND);
            cfg.mapBorderColor = ConfigJson.getInt(obj, "mapBorderColor", DEFAULT_MAP_BORDER);
            // "checkmarkSprites" (sprites vs font glyphs) is gone: the marks are Hypixel's unless he picks his own.
            cfg.setCheckmarkSource(ConfigJson.getInt(obj, "checkmarkSource", 0));

            cfg.mimicColor = ConfigJson.getInt(obj, "mimicColor", 0x33FF0000);

            loadThemes(cfg, obj);

            cfg.openKeyCode = com.killer560.hub.util.KeyUtil.sanitizeBind(ConfigJson.getInt(obj, "openKeyCode", -1));
            cfg.setMapScale(ConfigJson.getFloat(obj, "mapScale", 5f));
            cfg.setFontScale(ConfigJson.getFloat(obj, "fontScale", 1f));
            cfg.witherDoorOutlineColor = ConfigJson.getInt(obj, "witherDoorOutlineColor", DEFAULT_WITHER_DOOR_OUTLINE_COLOR);
            cfg.setWitherDoorOutlineThickness(ConfigJson.getInt(obj, "witherDoorOutlineThickness",
                    DEFAULT_WITHER_DOOR_OUTLINE_THICKNESS));
            migrateNoammLook(cfg, obj);
            // "mapRoomLabels" is gone: both maps read roomLabels and an old key is ignored.
            cfg.setPlayerNames(ConfigJson.getInt(obj, "playerNames", 0));
            cfg.setIconScale(ConfigJson.getFloat(obj, "iconScale", 1f));

            cfg.startKeyCode = com.killer560.hub.util.KeyUtil.sanitizeBind(ConfigJson.getInt(obj, "startKeyCode", -1));
            cfg.lockedDoorKeyCode = com.killer560.hub.util.KeyUtil.sanitizeBind(ConfigJson.getInt(obj, "lockedDoorKeyCode", -1));
            cfg.goSecretKeyCode = com.killer560.hub.util.KeyUtil.sanitizeBind(ConfigJson.getInt(obj, "goSecretKeyCode", -1));
            // Migration: an explicit "keepChunksLoaded" in a file saved before the default changed is honored; no key ships true.
            cfg.keepChunksLoaded = ConfigJson.getBool(obj, "keepChunksLoaded", true);
            cfg.yawStep = clamp(ConfigJson.getFloat(obj, "yawStep", 6f), 2f, 10f);
            cfg.pitchStep = clamp(ConfigJson.getFloat(obj, "pitchStep", 7f), 2f, 10f);
            cfg.hWeight = Math.max(1.0, Math.min(15.0, ConfigJson.getDouble(obj, "hWeight", 6.7)));
            cfg.setTimeoutMs(ConfigJson.getInt(obj, "timeoutMs", 670));
            cfg.setEtherwarpTickGap(ConfigJson.getInt(obj, "etherwarpTickGap", 1));
            cfg.setMapDoublePressMs(ConfigJson.getInt(obj, "mapDoublePressMs", 400));

            cfg.bloodRushKeyCode = com.killer560.hub.util.KeyUtil.sanitizeBind(ConfigJson.getInt(obj, "bloodRushKeyCode", -1));
            cfg.setBloodRushDoorTimeoutSec(ConfigJson.getInt(obj, "bloodRushDoorTimeoutSec", 15));
        }
        instance = cfg;
        migrateRoomPx(cfg);
    }

    /**
     * Once: moves a value that is exactly an OLD default (60% black background, orange border, Text Shadow off, Player
     * Heads off) to the new one, since a saved key would otherwise win. Anything else he set stays; the saved flag stops a rerun.
     */
    private static void migrateNoammLook(LiveMapConfig cfg, JsonObject obj) {
        if (ConfigJson.getBool(obj, "noammLook1019", false)) {
            return;
        }
        if (cfg.mapBackground == OLD_MAP_BACKGROUND) {
            cfg.mapBackground = DEFAULT_MAP_BACKGROUND;
        }
        if (cfg.mapBorderColor == OLD_MAP_BORDER) {
            cfg.mapBorderColor = DEFAULT_MAP_BORDER;
        }
        cfg.textShadow = true;
        cfg.playerHeads = true;
        cfg.onlyMyHead = false;
    }

    /**
     * The Room Size slider is gone; the map is sized by the HUD editor's scroll. A Room Size other than 16 is folded into the
     * map's HUD scale once, so the map keeps its size, and Room Size goes back to 16.
     */
    private static void migrateRoomPx(LiveMapConfig cfg) {
        if (cfg.roomPx == 16) {
            return;
        }
        try {
            com.killer560.hub.hud.HudConfig hud = com.killer560.hub.hud.HudConfig.getInstance();
            float scale = hud.getScale("live_map", 1f) * cfg.roomPx / 16f;
            hud.setScale("live_map", Math.max(0.25f, Math.min(6f, scale)));
            hud.save();
        } catch (RuntimeException ignored) {
            // HUD config unreadable: the map is simply drawn at Room Size 16
        }
        cfg.roomPx = 16;
        cfg.save();
    }

    public void save() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            JsonObject obj = new JsonObject();
            BOOLS.save(this, obj);
            obj.addProperty("playerHeadMarkers", playerHeads);
            obj.addProperty("onlyMyHead", onlyMyHead);
            obj.addProperty("roomPx", roomPx);
            obj.addProperty("roomLabels", roomLabels);
            obj.addProperty("roomLabelsOn", roomLabelsOn);

            obj.addProperty("darkenUnopened", darkenUnopened);
            obj.addProperty("darkenUnopenedDefault1019", true);
            obj.addProperty("darkenUnopenedNoamm1019", true);
            obj.addProperty("mapBackground", mapBackground);
            obj.addProperty("mapBorderColor", mapBorderColor);
            obj.addProperty("checkmarkSource", checkmarkSource);
            obj.addProperty("mimicColor", mimicColor);

            obj.addProperty("mapThemeName", mapTheme.name());
            com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
            for (MapThemes.Scheme s : schemes) {
                JsonObject o = new JsonObject();
                o.addProperty("name", s.name);
                com.google.gson.JsonArray cols = new com.google.gson.JsonArray();
                for (int c : s.colors) {
                    cols.add(c);
                }
                o.add("colors", cols);
                arr.add(o);
            }
            obj.add("mapSchemes", arr);
            obj.addProperty("activeScheme", activeScheme);

            obj.addProperty("openKeyCode", openKeyCode);
            obj.addProperty("mapScale", mapScale);
            obj.addProperty("fontScale", fontScale);
            obj.addProperty("witherDoorOutlineColor", witherDoorOutlineColor);
            obj.addProperty("witherDoorOutlineThickness", witherDoorOutlineThickness);
            obj.addProperty("noammLook1019", true);
            obj.addProperty("playerNames", playerNames);
            obj.addProperty("iconScale", iconScale);

            obj.addProperty("startKeyCode", startKeyCode);
            obj.addProperty("lockedDoorKeyCode", lockedDoorKeyCode);
            obj.addProperty("goSecretKeyCode", goSecretKeyCode);
            obj.addProperty("keepChunksLoaded", keepChunksLoaded);
            obj.addProperty("yawStep", yawStep);
            obj.addProperty("pitchStep", pitchStep);
            obj.addProperty("hWeight", hWeight);
            obj.addProperty("timeoutMs", timeoutMs);
            obj.addProperty("etherwarpTickGap", etherwarpTickGap);
            obj.addProperty("mapDoublePressMs", mapDoublePressMs);

            obj.addProperty("bloodRushKeyCode", bloodRushKeyCode);
            obj.addProperty("bloodRushDoorTimeoutSec", bloodRushDoorTimeoutSec);
            Files.writeString(CONFIG_PATH, GSON.toJson(obj), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    private static boolean gate() {
        return com.killer560.hub.util.SkyblockGate.allows();
    }

    private static final boolean INTERACTIVE = com.killer560.hub.modules.Modules.installed("interactivemap");

    private static boolean cheatGate() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && INTERACTIVE && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean isEnabled() {
        return enabled && gate();
    }

    public boolean isEnabledRaw() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isShowTeammates() {
        return showTeammates;
    }

    public void setShowTeammates(boolean showTeammates) {
        this.showTeammates = showTeammates;
    }

    public boolean isLeapNames() {
        return leapNames;
    }

    public void setLeapNames(boolean v) {
        this.leapNames = v;
    }

    public boolean isClassRecolorTeammates() {
        return classRecolorTeammates;
    }

    public void setClassRecolorTeammates(boolean classRecolorTeammates) {
        this.classRecolorTeammates = classRecolorTeammates;
    }

    public boolean isMarkReportedRooms() {
        return markReportedRooms;
    }

    public void setMarkReportedRooms(boolean markReportedRooms) {
        this.markReportedRooms = markReportedRooms;
    }

    public boolean isPlayerHeads() {
        return playerHeads;
    }

    public boolean isOnlyMyHead() {
        return onlyMyHead;
    }

    public void setOnlyMyHead(boolean onlyMyHead) {
        this.onlyMyHead = onlyMyHead;
    }

    /** Whether teammates are drawn as heads. Only My Head counts only while its row is shown. */
    boolean teammateHeads() {
        return playerHeads && !(showTeammates && onlyMyHead);
    }

    public void setPlayerHeads(boolean playerHeads) {
        this.playerHeads = playerHeads;
    }

    public int getRoomPx() {
        return roomPx;
    }

    /** Load-only: Room Size is no longer a setting (see {@link #migrateRoomPx}), so nothing else may set it. */
    private void setRoomPx(int roomPx) {
        this.roomPx = Math.max(8, Math.min(40, roomPx));
    }

    public static final String[] ROOM_LABEL_NAMES = {"Off", "Checkmarks", "Secrets", "Room Name", "Room Name + Secrets"};
    /** The styles the selector offers (no Off: that is the switch). */
    public static final String[] ROOM_LABEL_STYLES = {"Checkmarks", "Secrets", "Room Name", "Room Name + Secrets"};

    /** What the painters read: the style, or 0 while the switch is off. */
    public int getRoomLabels() {
        return roomLabelsOn ? roomLabels : 0;
    }

    /** 0 switches the labels off (the style is kept); 1..4 sets the style and switches them on. */
    public void setRoomLabels(int roomLabels) {
        if (roomLabels == 0) {
            roomLabelsOn = false;
            return;
        }
        this.roomLabels = roomLabels < 0 || roomLabels >= ROOM_LABEL_NAMES.length ? 1 : roomLabels;
        roomLabelsOn = true;
    }

    public boolean isRoomLabelsOn() {
        return roomLabelsOn;
    }

    public void setRoomLabelsOn(boolean on) {
        roomLabelsOn = on;
    }

    /** The style as an index of {@link #ROOM_LABEL_STYLES}, kept while the labels are off. */
    public int getRoomLabelStyle() {
        return roomLabels - 1;
    }

    public void setRoomLabelStyle(int index) {
        roomLabels = Math.max(0, Math.min(ROOM_LABEL_STYLES.length - 1, index)) + 1;
    }

    public boolean isColourByType() {
        return colourByType;
    }

    public void setColourByType(boolean v) {
        this.colourByType = v;
    }

    /** The palette the maps paint with right now: the active theme's, or the active Custom scheme's. Never changed by the caller. */
    public int[] palette() {
        if (mapTheme == MapThemes.Theme.CUSTOM) {
            MapThemes.Scheme s = activeSchemeOrNull();
            return s == null ? MapThemes.REAL : s.colors;
        }
        return MapThemes.preset(mapTheme);
    }

    public int getColorNormal() {
        return palette()[MapThemes.NORMAL];
    }

    public int getColorEntrance() {
        return palette()[MapThemes.ENTRANCE];
    }

    public int getColorPuzzle() {
        return palette()[MapThemes.PUZZLE];
    }

    public int getColorTrap() {
        return palette()[MapThemes.TRAP];
    }

    public int getColorMiniboss() {
        return palette()[MapThemes.MINIBOSS];
    }

    public int getColorFairy() {
        return palette()[MapThemes.FAIRY];
    }

    public int getColorBlood() {
        return palette()[MapThemes.BLOOD];
    }

    public int getColorRare() {
        return palette()[MapThemes.RARE];
    }

    public int getColorUnopened() {
        return palette()[MapThemes.UNOPENED];
    }

    public int getColorWitherDoor() {
        return palette()[MapThemes.WITHER_DOOR];
    }

    /** One {@link MapThemes} slot of the active palette, with what it follows filled in. */
    public int color(int slot) {
        return MapThemes.effective(palette(), slot);
    }

    public float getDarkenUnopened() {
        return darkenUnopened;
    }

    public void setDarkenUnopened(float v) {
        this.darkenUnopened = clamp(v, 0f, 0.9f);
    }

    /** The background as drawn: his own color, else the map theme's. */
    public int getMapBackground() {
        return mapBackground == DEFAULT_MAP_BACKGROUND ? color(MapThemes.BACKGROUND) : mapBackground;
    }

    public void setMapBackground(int v) {
        this.mapBackground = v;
    }

    /** The border as drawn: a picked color, else the map theme's, else the menu theme's accent (the Amber menu keeps white). */
    public int drawnBorderColor() {
        if (mapBorderColor == DEFAULT_MAP_BORDER && palette()[MapThemes.BORDER] != MapThemes.FOLLOW) {
            return palette()[MapThemes.BORDER];
        }
        return mapBorderColor == DEFAULT_MAP_BORDER && com.killer560.hub.gui.ThemeAccent.themed() != null
                ? com.killer560.hub.gui.ThemeAccent.accent(0xFFCC6600) : mapBorderColor;
    }

    /** The Wither Door Outline as drawn: the default amber follows the theme, a picked color stays. */
    public int drawnWitherDoorOutlineColor() {
        return witherDoorOutlineColor == DEFAULT_WITHER_DOOR_OUTLINE_COLOR
                ? com.killer560.hub.gui.ThemeAccent.light(DEFAULT_WITHER_DOOR_OUTLINE_COLOR) : witherDoorOutlineColor;
    }

    /** The Border Color swatch: his own color, else the map theme's. */
    public int getMapBorderColor() {
        int theme = palette()[MapThemes.BORDER];
        return mapBorderColor == DEFAULT_MAP_BORDER && theme != MapThemes.FOLLOW ? theme : mapBorderColor;
    }

    public void setMapBorderColor(int v) {
        this.mapBorderColor = v;
    }

    public boolean isCustomCheckmarks() {
        return customCheckmarks;
    }

    public void setCustomCheckmarks(boolean v) {
        this.customCheckmarks = v;
    }

    public static final String[] CHECKMARK_SOURCE_NAMES = {"Mod Sprites", "Your Own"};

    public int getCheckmarkSource() {
        return checkmarkSource;
    }

    public void setCheckmarkSource(int v) {
        this.checkmarkSource = v < 0 || v >= CHECKMARK_SOURCE_NAMES.length ? 0 : v;
    }

    // ---------------------------------------------------------------- funny map (cheat)

    /** The setting as saved, whichever build reads it. */
    public boolean isFunnyMapRaw() {
        return funnyMap;
    }

    public void setFunnyMap(boolean v) {
        this.funnyMap = v;
    }

    /** Whether the Dungeon Map may draw what the world scan found beyond the map item. Cheat build only: on the legit jar javac folds this to false. */
    public boolean isFunnyMap() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && funnyMap && !StreamSafeMap.hidingFunny();
    }

    public boolean isStreamSafeRaw() {
        return streamSafe;
    }

    public void setStreamSafe(boolean v) {
        this.streamSafe = v;
    }

    /** Stream Safe applies: cheat build, Funny Map on, the switch on. */
    public boolean isStreamSafe() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && funnyMap
                && com.killer560.hub.util.StreamSafeOverlay.on(streamSafe);
    }

    public boolean isShowMimicRoomRaw() {
        return showMimicRoom;
    }

    public void setShowMimicRoom(boolean v) {
        this.showMimicRoom = v;
    }

    /** The cheat build's mimic SCAN (a trapped chest found before anyone opened it): Funny Map and Show Mimic Room. */
    public boolean isMimicScan() {
        return isFunnyMap() && showMimicRoom;
    }

    /** The mimic room's tint. The legit jar has no setting for it and always paints the 20% red. */
    public int getMimicColor() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED ? mimicColor : 0x33FF0000;
    }

    public int getMimicColorRaw() {
        return mimicColor;
    }

    public void setMimicColor(int v) {
        this.mimicColor = v;
    }

    public MapThemes.Theme getMapTheme() {
        return mapTheme;
    }

    /** The NoammAddons theme is a whole look, not only colors: frame, unexplored shade, door shade, name gray and his own marker ({@link MapPainter}, {@link LiveMapHudElement}). */
    public boolean noammStyle() {
        return mapTheme == MapThemes.Theme.NOAMM;
    }

    /** Picks a theme. Custom with no scheme saved yet starts one from the palette on screen. Caller saves. */
    public void setMapTheme(MapThemes.Theme theme) {
        MapThemes.Theme next = theme == null ? MapThemes.Theme.REAL : theme;
        if (next == MapThemes.Theme.CUSTOM && schemes.isEmpty()) {
            schemes.add(new MapThemes.Scheme("Scheme 1", palette()));
            activeScheme = 0;
        }
        mapTheme = next;
    }

    /** Test and settings hook: the theme by its enum name ("REAL", "OCEAN", "CUSTOM"...). */
    public void setMapThemeName(String name) {
        setMapTheme(MapThemes.Theme.parse(name));
    }

    public java.util.List<MapThemes.Scheme> getSchemes() {
        return java.util.Collections.unmodifiableList(schemes);
    }

    public int getActiveScheme() {
        return schemes.isEmpty() ? -1 : Math.max(0, Math.min(activeScheme, schemes.size() - 1));
    }

    public MapThemes.Scheme activeSchemeOrNull() {
        int i = getActiveScheme();
        return i < 0 ? null : schemes.get(i);
    }

    /** Makes scheme {@code i} the one Custom paints with, and switches to Custom. Caller saves. */
    public void useScheme(int i) {
        if (i >= 0 && i < schemes.size()) {
            activeScheme = i;
            mapTheme = MapThemes.Theme.CUSTOM;
        }
    }

    /** "New Custom Scheme": starts from the palette on screen, made active (Custom). Caller saves. @return its index */
    public int newScheme() {
        java.util.Set<String> taken = new java.util.HashSet<>();
        for (MapThemes.Scheme s : schemes) {
            taken.add(s.name);
        }
        int n = schemes.size() + 1;
        while (taken.contains("Scheme " + n)) {
            n++;
        }
        schemes.add(new MapThemes.Scheme("Scheme " + n, palette()));
        activeScheme = schemes.size() - 1;
        mapTheme = MapThemes.Theme.CUSTOM;
        return activeScheme;
    }

    public void renameScheme(int i, String name) {
        if (i >= 0 && i < schemes.size()) {
            String n = MapThemes.cleanName(name);
            schemes.get(i).name = n.isEmpty() ? "Scheme " + (i + 1) : n;
        }
    }

    public void setSchemeColor(int i, int slot, int argb) {
        if (i >= 0 && i < schemes.size() && slot >= 0 && slot < MapThemes.COUNT) {
            // Background and border keep their alpha.
            schemes.get(i).colors[slot] = slot == MapThemes.BACKGROUND || slot == MapThemes.BORDER
                    ? argb : argb | 0xFF000000;
        }
    }

    /** Scheme {@code i}'s colors back to Hypixel's own. Caller saves. */
    public void resetScheme(int i) {
        if (i >= 0 && i < schemes.size()) {
            System.arraycopy(MapThemes.REAL, 0, schemes.get(i).colors, 0, MapThemes.COUNT);
        }
    }

    /** Deletes scheme {@code i}; with none left the map goes back to Real Map. Caller saves. */
    public void deleteScheme(int i) {
        if (i < 0 || i >= schemes.size()) {
            return;
        }
        schemes.remove(i);
        if (activeScheme >= i && activeScheme > 0) {
            activeScheme--;
        }
        if (schemes.isEmpty()) {
            activeScheme = 0;
            if (mapTheme == MapThemes.Theme.CUSTOM) {
                mapTheme = MapThemes.Theme.REAL;
            }
        }
    }

    /**
     * Reads the theme and the saved schemes. An old config ({@code mapTheme} 0 Real, 1 removed or 2 Custom, live colors as
     * {@code colorNormal}..., old slot as {@code customColorNormal}...) whose theme was Custom or whose live colors were
     * hand-edited keeps them as "Scheme 1" (a different Custom slot as "Saved Custom").
     */
    private static void loadThemes(LiveMapConfig cfg, JsonObject obj) {
        if (obj.has("mapSchemes") && obj.get("mapSchemes").isJsonArray()) {
            for (com.google.gson.JsonElement e : obj.getAsJsonArray("mapSchemes")) {
                if (!e.isJsonObject()) {
                    continue;
                }
                JsonObject o = e.getAsJsonObject();
                int[] cols = MapThemes.real();
                if (o.has("colors") && o.get("colors").isJsonArray()) {
                    com.google.gson.JsonArray a = o.getAsJsonArray("colors");
                    for (int k = 0; k < Math.min(a.size(), MapThemes.COUNT); k++) {
                        try {
                            cols[k] = a.get(k).getAsInt();
                        } catch (RuntimeException ignored) {
                            // a hand-edited entry that is not a number keeps Hypixel's color
                        }
                    }
                }
                String name = o.has("name") && o.get("name").isJsonPrimitive() ? o.get("name").getAsString() : "";
                name = MapThemes.cleanName(name);
                cfg.schemes.add(new MapThemes.Scheme(name.isEmpty() ? "Scheme " + (cfg.schemes.size() + 1) : name, cols));
            }
            cfg.activeScheme = ConfigJson.getInt(obj, "activeScheme", 0);
            cfg.mapTheme = MapThemes.Theme.parse(ConfigJson.getString(obj, "mapThemeName", "REAL"));
        } else {
            String[] keys = {"Normal", "Entrance", "Puzzle", "Trap", "Miniboss", "Fairy", "Blood", "Rare", "Unopened",
                    "WitherDoor"};
            int old = ConfigJson.getInt(obj, "mapTheme", 0);
            int[] live = MapThemes.real();
            int[] custom = MapThemes.real();
            boolean anyCustom = false;
            for (int k = 0; k < keys.length; k++) {
                live[k] = ConfigJson.getInt(obj, "color" + keys[k], live[k]);
                custom[k] = ConfigJson.getInt(obj, "customColor" + keys[k], custom[k]);
            }
            anyCustom = !java.util.Arrays.equals(custom, MapThemes.REAL)
                    && !java.util.Arrays.equals(custom, MapThemes.HYPIXEL_ITEM);
            boolean liveIsStock = java.util.Arrays.equals(live, MapThemes.REAL)
                    || java.util.Arrays.equals(live, MapThemes.HYPIXEL_ITEM);
            // 1 was the removed Amber theme: Real Map.
            if (old == 2 || old != 1 && !liveIsStock) {
                cfg.schemes.add(new MapThemes.Scheme("Scheme 1", live));
                cfg.mapTheme = MapThemes.Theme.CUSTOM;
            } else {
                cfg.mapTheme = MapThemes.Theme.REAL;
            }
            if (anyCustom && !java.util.Arrays.equals(custom, live)) {
                cfg.schemes.add(new MapThemes.Scheme("Saved Custom", custom));
            }
        }
        if (cfg.mapTheme == MapThemes.Theme.CUSTOM && cfg.schemes.isEmpty()) {
            cfg.mapTheme = MapThemes.Theme.REAL;
        }
    }

    public boolean isInteractiveMapEnabled() {
        return interactiveMapEnabled && cheatGate();
    }

    public boolean isInteractiveMapEnabledRaw() {
        return interactiveMapEnabled;
    }

    public void setInteractiveMapEnabled(boolean v) {
        this.interactiveMapEnabled = v;
    }

    public int getOpenKeyCode() {
        return openKeyCode;
    }

    public void setOpenKeyCode(int v) {
        this.openKeyCode = com.killer560.hub.util.KeyUtil.sanitizeBind(v);
    }

    public boolean isCloseOnRepress() {
        return closeOnRepress;
    }

    public void setCloseOnRepress(boolean v) {
        this.closeOnRepress = v;
    }

    public float getMapScale() {
        return mapScale;
    }

    public void setMapScale(float v) {
        this.mapScale = clamp(v, 1f, 10f);
    }

    public float getFontScale() {
        return fontScale;
    }

    public void setFontScale(float v) {
        this.fontScale = clamp(v, 0.5f, 3f);
    }

    public boolean isTextShadow() {
        return textShadow;
    }

    public void setTextShadow(boolean v) {
        this.textShadow = v;
    }

    public boolean isWitherDoorOutline() {
        return witherDoorOutline;
    }

    public void setWitherDoorOutline(boolean v) {
        this.witherDoorOutline = v;
    }

    public int getWitherDoorOutlineColor() {
        return witherDoorOutlineColor;
    }

    public void setWitherDoorOutlineColor(int argb) {
        this.witherDoorOutlineColor = argb;
    }

    public int getWitherDoorOutlineThickness() {
        return witherDoorOutlineThickness;
    }

    public void setWitherDoorOutlineThickness(int rings) {
        this.witherDoorOutlineThickness = Math.max(MIN_WITHER_DOOR_OUTLINE_THICKNESS,
                Math.min(MAX_WITHER_DOOR_OUTLINE_THICKNESS, rings));
    }

    public boolean isMapControlsExpanded() {
        return mapControlsExpanded;
    }

    public void setMapControlsExpanded(boolean v) {
        this.mapControlsExpanded = v;
    }

    public boolean isClassBorderColour() {
        return classBorderColour;
    }

    public void setClassBorderColour(boolean v) {
        this.classBorderColour = v;
    }

    public static final String[] PLAYER_NAME_MODES = {"Off", "Holding Leap", "Always"};

    public int getPlayerNames() {
        return playerNames;
    }

    public void setPlayerNames(int v) {
        this.playerNames = v < 0 || v >= PLAYER_NAME_MODES.length ? 0 : v;
    }

    public float getIconScale() {
        return iconScale;
    }

    public void setIconScale(float v) {
        this.iconScale = clamp(v, 0.5f, 3f);
    }

    public boolean isShowExtraInfo() {
        return showExtraInfo;
    }

    public void setShowExtraInfo(boolean v) {
        this.showExtraInfo = v;
    }

    // ---------------------------------------------------------------- teleport pathing / automation (cheat)
    // Every getter below is gated on Interactive Map's own cheatGate().

    public int getStartKeyCode() {
        return startKeyCode;
    }

    public void setStartKeyCode(int v) {
        this.startKeyCode = com.killer560.hub.util.KeyUtil.sanitizeBind(v);
    }

    public int getLockedDoorKeyCode() {
        return lockedDoorKeyCode;
    }

    public void setLockedDoorKeyCode(int v) {
        this.lockedDoorKeyCode = com.killer560.hub.util.KeyUtil.sanitizeBind(v);
    }

    public int getGoSecretKeyCode() {
        return goSecretKeyCode;
    }

    public void setGoSecretKeyCode(int v) {
        this.goSecretKeyCode = com.killer560.hub.util.KeyUtil.sanitizeBind(v);
    }

    public boolean isFaceDoorOnArrival() {
        return faceDoorOnArrival;
    }

    public void setFaceDoorOnArrival(boolean v) {
        this.faceDoorOnArrival = v;
    }

    /** Read off the network thread by the chunk-forget mixin. */
    public boolean isKeepChunksLoaded() {
        return keepChunksLoaded && (interactiveMapEnabled || bloodRushEnabled) && cheatGate();
    }

    public boolean isKeepChunksLoadedRaw() {
        return keepChunksLoaded;
    }

    public void setKeepChunksLoaded(boolean v) {
        this.keepChunksLoaded = v;
    }

    public float getYawStep() {
        return yawStep;
    }

    public float getPitchStep() {
        return pitchStep;
    }

    public double getHWeight() {
        return hWeight;
    }

    public int getEtherwarpTickGap() {
        return etherwarpTickGap;
    }

    public void setEtherwarpTickGap(int v) {
        this.etherwarpTickGap = Math.max(MIN_ETHERWARP_TICK_GAP, Math.min(MAX_ETHERWARP_TICK_GAP, v));
    }

    public int getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(int v) {
        this.timeoutMs = Math.max(200, Math.min(1000, v));
    }

    public boolean isShowEtherwarpPath() {
        return showEtherwarpPath && cheatGate();
    }

    public boolean isShowEtherwarpPathRaw() {
        return showEtherwarpPath;
    }

    public void setShowEtherwarpPath(boolean v) {
        this.showEtherwarpPath = v;
    }

    public boolean isMapRetargetMidPath() {
        return mapRetargetMidPath;
    }

    public void setMapRetargetMidPath(boolean v) {
        this.mapRetargetMidPath = v;
    }

    public boolean isMapDoublePressStartNode() {
        return mapDoublePressStartNode;
    }

    public void setMapDoublePressStartNode(boolean v) {
        this.mapDoublePressStartNode = v;
    }

    public int getMapDoublePressMs() {
        return mapDoublePressMs;
    }

    /** Clamped to the slider's own 150-1000 range, which contains the 400 default (a clamp excluding the default makes it unreachable). */
    public void setMapDoublePressMs(int v) {
        this.mapDoublePressMs = Math.max(150, Math.min(1000, v));
    }

    // ---------------------------------------------------------------- auto blood rush (cheat)

    public boolean isBloodRushEnabled() {
        return bloodRushEnabled && cheatGate();
    }

    public boolean isBloodRushEnabledRaw() {
        return bloodRushEnabled;
    }

    public void setBloodRushEnabled(boolean v) {
        this.bloodRushEnabled = v;
    }

    public int getBloodRushKeyCode() {
        return bloodRushKeyCode;
    }

    public void setBloodRushKeyCode(int v) {
        this.bloodRushKeyCode = com.killer560.hub.util.KeyUtil.sanitizeBind(v);
    }

    public int getBloodRushDoorTimeoutSec() {
        return bloodRushDoorTimeoutSec;
    }

    public void setBloodRushDoorTimeoutSec(int v) {
        this.bloodRushDoorTimeoutSec = Math.max(5, Math.min(60, v));
    }
}
