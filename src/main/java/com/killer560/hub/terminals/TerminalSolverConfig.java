package com.killer560.hub.terminals;

import com.killer560.hub.util.BoolFields;
import com.killer560.hub.util.ModPaths;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;
import java.util.Random;

/** Persisted Terminal Solver settings, see {@link TerminalSolverFeature}. Ships disabled; each terminal type has its own toggle. */
public final class TerminalSolverConfig {

    public static final float MIN_SCALE = 0.5f;
    public static final float MAX_SCALE = 5.0f;

    // Auto Terminals is a macro, gated to the cheat build (see isAutoTerminalsEnabled()).
    public static final int MIN_AUTO_CLICK_DELAY_MS = 80;
    public static final int MAX_AUTO_CLICK_DELAY_MS = 500;
    public static final int MIN_MELODY_LOOKAHEAD = 0;
    /** Extra rows clicked after the one proper click; 0 = only the proper click. */
    public static final int MAX_MELODY_LOOKAHEAD = 2;
    /** Saved files without this marker counted the lookahead as TOTAL clicks (the proper one included); they are migrated on load. */
    private static final int MELODY_LOOKAHEAD_FORMAT = 2;

    // Hold To Click (legit and cheat): first delay then repeat, like a held key; each repeat only clicks a correct slot.
    public static final int MIN_HOLD_FIRST_DELAY_MS = 0;
    public static final int MAX_HOLD_FIRST_DELAY_MS = 1000;
    /** One client tick: ActionGate allows one interaction a tick, so a shorter repeat could not go out anyway. */
    public static final int MIN_HOLD_REPEAT_MS = 50;
    public static final int MAX_HOLD_REPEAT_MS = 500;
    /** Stream Safe's Cursor Speed, percent of a practiced hand (FakeCursor's motion model, 100 = typical). */
    public static final int MIN_FAKE_CURSOR_SPEED = 50;
    public static final int MAX_FAKE_CURSOR_SPEED = 300;
    public static final int MIN_FIRST_CLICK_DELAY_MS = 0;
    public static final int MAX_FIRST_CLICK_DELAY_MS = 300;
    /** The most terminal clicks any burst sends in one tick: Hypixel takes 5 in 10 ticks. */
    public static final int MAX_BURST_SIZE = 5;
    public static final int DEFAULT_BURST_SIZE = 5;
    /** Delay Between Bursts tops out where the Min/Max Delay does. */
    public static final int MAX_BURST_DELAY_MS = MAX_AUTO_CLICK_DELAY_MS;
    /** Stream Safe's Reaction Time: the median pause before each move, ms (the next slot is in view while the hand moves). */
    public static final int MIN_CURSOR_REACTION_MS = 60;
    public static final int MAX_CURSOR_REACTION_MS = 400;
    /** Stream Safe's Miss Chance and Overshoot Chance, percent of moves. */
    public static final int MAX_CURSOR_MISS_CHANCE = 30;
    public static final int MAX_CURSOR_OVERSHOOT_CHANCE = 50;

    // Hover Terminals is a macro gated like Auto Terminals (cheat build, Skyblock, own toggle). The delay is the least time
    // BETWEEN two hover clicks; 0 = one click a tick.
    public static final int MIN_HOVER_DELAY_MS = 0;
    public static final int MAX_HOVER_DELAY_MS = 300;
    public static final int MIN_HOVER_JITTER_MS = 0;
    public static final int MAX_HOVER_JITTER_MS = 250;

    /** Alpha floor for every overlay color except {@link OverlayColor#PANEL_BACKGROUND} (forced opaque): alpha 0 would
     *  draw nothing and read as a broken solver; the per-type toggles turn a highlight off. */
    public static final int MIN_OVERLAY_ALPHA = 0x10;

    /** Every color the terminal overlays draw with. Roles that carry meaning stay separate (Numbers' next / after-next /
     *  3rd tier, Rubix's left vs right click, Melody's endpoint / moving piece / button / track). */
    public enum OverlayColor {
        PANES("colorPanes", "Panes Color", 0xFFFFA500, false),
        NUMBERS_NEXT("colorNumbersNext", "Numbers Next Color", 0xFFFFA500, false),
        NUMBERS_AFTER_NEXT("colorNumbersAfterNext", "Numbers After Next Color", 0xFFB37744, false),
        NUMBERS_THIRD("colorNumbersThird", "Numbers 3rd Color", 0xFF4D3319, false),
        STARTS_WITH("colorStartsWith", "Starts With Color", 0xFFFFA500, false),
        SELECT("colorSelect", "Select All Color", 0xFFFFA500, false),
        RUBIX_LEFT_CLICK("colorRubixLeftClick", "Rubix Left Click Color", 0xFFFF8C00, false),
        RUBIX_RIGHT_CLICK("colorRubixRightClick", "Rubix Right Click Color", 0xFF3399FF, false),
        MELODY_ENDPOINT("colorMelodyEndpoint", "Melody Endpoint Color", 0xFFFFA500, false),
        MELODY_MOVING("colorMelodyMoving", "Melody Moving Piece Color", 0xFFFFA500, false),
        MELODY_BUTTON("colorMelodyButton", "Melody Button Color", 0xFFFFA500, false),
        MELODY_TRACK("colorMelodyTrack", "Melody Track Color", 0xFFCDA775, false),
        /** Forced opaque on load and set: a translucent fill lets the real screen's ghost text bleed through. */
        PANEL_BACKGROUND("colorPanelBackground", "Panel Background Color", 0xFF241206, true),
        PANEL_BORDER("colorPanelBorder", "Panel Border Color", 0xFFFFA500, false),
        /** The little per-slot label drawn over the vanilla (non-Custom-GUI) overlay. */
        LABEL_TEXT("colorLabelText", "Label Text Color", 0xFFFFFFFF, false),
        /** Rubix's click-count number, drawn centered inside its filled Custom GUI cell. */
        RUBIX_COUNT_TEXT("colorRubixCountText", "Rubix Count Text Color", 0xFF000000, false);

        private final String key;
        private final String label;
        private final int defaultArgb;
        private final boolean forceOpaque;

        OverlayColor(String key, String label, int defaultArgb, boolean forceOpaque) {
            this.key = key;
            this.label = label;
            this.defaultArgb = defaultArgb;
            this.forceOpaque = forceOpaque;
        }

        /** JSON key in {@code killer560smod-terminalsolver.json}. */
        public String key() { return key; }

        /** Button label; ends in "Color" so its lower-cased form is a unique {@code SettingTooltipsData} key. */
        public String label() { return label; }

        public int defaultArgb() { return defaultArgb; }

        /** See {@link TerminalSolverConfig#MIN_OVERLAY_ALPHA} and {@link #PANEL_BACKGROUND}. */
        public int sanitize(int argb) {
            if (forceOpaque) return argb | 0xFF000000;
            int alpha = (argb >>> 24) & 0xFF;
            return alpha >= MIN_OVERLAY_ALPHA ? argb : (MIN_OVERLAY_ALPHA << 24) | (argb & 0x00FFFFFF);
        }
    }


    private static final Random RANDOM = new Random();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-terminalsolver.json");

    private static TerminalSolverConfig instance;

    private boolean enabled = false;
    private float scale = 1.0f;
    private boolean panesEnabled = true;
    private boolean rubixEnabled = true;
    private boolean numbersEnabled = true;
    private boolean startsWithEnabled = true;
    private boolean selectEnabled = true;
    private boolean melodyEnabled = true;
    /** Sends your position to party chat when the solver detects the Melody terminal opening (TerminalSolverFeature#beginTerminal). */
    private boolean melodySendCoordsOnOpen = false;
    /** Party-chat "Melody 1/3 (33%)" as each row is done. */
    private boolean melodySendProgress = false;
    /** Send Melody Progress template: {done}, {rows}, {pct}; blank = {@link #DEFAULT_PROGRESS_MESSAGE}. */
    private String melodyProgressMessage = DEFAULT_PROGRESS_MESSAGE;
    public static final String DEFAULT_PROGRESS_MESSAGE = "Melody {done}/{rows} - {pct}%";
    private boolean customGuiEnabled = false;
    /** Numbers: an optional 3rd tier (next-after-that) on top of current + next. */
    private boolean numbersThreeTierReveal = false;

    // Auto Terminals: the master toggle gates every type below it.
    private boolean autoTerminalsEnabled = false;
    private boolean autoPanesEnabled = false;
    private boolean autoRubixEnabled = false;
    private boolean autoNumbersEnabled = false;
    private boolean autoStartsWithEnabled = false;
    private boolean autoSelectEnabled = false;
    private boolean autoMelodyEnabled = false;
    // Each click waits a fresh random delay in [min, max].
    private int autoClickMinDelayMs = 120;
    private int autoClickMaxDelayMs = 160;
    /** Hides the real mouse pointer while auto clicks are landing (screen-share privacy). */
    private boolean hideMouseCursor = false;
    /** Stream Safe: Auto Terminals clicks through a drawn human cursor and only when it has arrived and pressed; the Min/Max
     *  delays are replaced by the cursor's Speed / Reaction Time. Off: Min/Max timing and no cursor drawn. */
    private boolean autoStreamSafe = false;
    private ClickOrder autoClickOrder = ClickOrder.FIRST;
    /** Queue Terms (cheat): your own clicks on right slots wait for the server's answer to the click before and go one per update. */
    private boolean queueTerms = false;
    /** Camera Drift (cheat): the look eases a little toward where the last two auto clicks were heading. */
    private boolean cameraDrift = false;
    /** ms Auto Terminals waits after a terminal stabilizes before its first click. */
    private int firstClickDelayMs = 150;
    /** Auto Terminals skips First Click Delay for the Melody terminal only. */
    private boolean noFirstClickDelayMelody = false;
    /** Burst Finish: once the clicks left are at most Burst Size, send them all in one tick. */
    private boolean burstFinish = false;
    private int burstSize = DEFAULT_BURST_SIZE;
    /** Mode: Burst: no single paced click, every click goes in bursts of up to Max Clicks Per Burst, Delay Between Bursts
     *  apart. Melody is the same in both modes. */
    private boolean burstMode = false;
    private int burstClicks = DEFAULT_BURST_SIZE;
    private int burstDelayMs = 0;
    private int cursorReactionMs = 130;
    private int cursorMissChance = 6;
    private int cursorOvershootChance = 18;
    // A stray manual click mid-auto-click could fight the bot; on by default.
    private boolean blockInputWhileAutoClicking = true;
    private boolean announceCompletionTime = true;
    /** How many EXTRA rows get clicked after a real Melody match (0 = only the matched row), gambling the column repeats;
     *  see MELODY_LOOKAHEAD_FORMAT for the old meaning. */
    private int melodyLookaheadClicks = 0;
    /** Gates when the lookahead burst may fire. EDGES (default): only when the matched target is the first or last slot of the
     *  track; a middle slot is clicked live, one row at a time. ALL: from a match at any row, ignoring melodyLookaheadClicks
     *  and bursting every remaining row. */
    private MelodySkipMode melodySkipMode = MelodySkipMode.EDGES;
    // Hover Terminals: see MIN_HOVER_DELAY_MS and HoverTerminalFeature.
    private boolean hoverTerminalsEnabled = false;
    private int hoverDelayMs = 100;
    /** Opt-in humanizing jitter on the hover delay (a constant gap is a detectable signature). */
    private int hoverJitterMs = 0;
    /** A Melody hover click cannot come from solver highlights (it has no solved set): the rest on the row button ARMS it and
     *  the click fires when its indicator lines up. */
    private boolean hoverMelodyEnabled = true;
    /** Saved files without this marker were written while Hover Melody defaulted OFF; they load ON. */
    private static final int HOVER_MELODY_FORMAT = 2;
    // Hold To Click: see HoldToClickFeature. Off by default, both builds.
    private boolean holdToClickEnabled = false;
    private int holdToClickFirstDelayMs = 250;
    private int holdToClickRepeatMs = 75;
    /** Stream Safe's cursor speed in percent of a human hand (100 = human). */
    private int fakeCursorSpeed = 100;
    /** Never null, always fully populated by the constructor. */
    private final Map<OverlayColor, Integer> overlayColors = new EnumMap<>(OverlayColor.class);

    /** See {@link #melodySkipMode}'s own doc. */
    public enum MelodySkipMode {
        ALL, EDGES
    }

    /** Which highlighted slot Auto Terminals clicks next (Numbers keeps its fixed order, Stream Safe its own human order).
     *  Closest and Furthest measure from the slot clicked last (the top-left corner before the first click). */
    public enum ClickOrder {
        FIRST("First"), RANDOM("Random"), CLOSEST("Closest"), FURTHEST("Furthest");

        public final String label;

        ClickOrder(String label) { this.label = label; }

        public ClickOrder next(int dir) { return values()[Math.floorMod(ordinal() + dir, values().length)]; }
    }

    private TerminalSolverConfig() {
        for (OverlayColor c : OverlayColor.values()) {
            overlayColors.put(c, c.defaultArgb());
        }
    }

    public static TerminalSolverConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    /** The plain on/off settings: key, default, and how to read and write the field. */
    private static final BoolFields<TerminalSolverConfig> BOOLS = new BoolFields<TerminalSolverConfig>()
            .add("enabled", false, c -> c.enabled, (c, v) -> c.enabled = v)
            .add("panesEnabled", true, c -> c.panesEnabled, (c, v) -> c.panesEnabled = v)
            .add("rubixEnabled", true, c -> c.rubixEnabled, (c, v) -> c.rubixEnabled = v)
            .add("numbersEnabled", true, c -> c.numbersEnabled, (c, v) -> c.numbersEnabled = v)
            .add("startsWithEnabled", true, c -> c.startsWithEnabled, (c, v) -> c.startsWithEnabled = v)
            .add("selectEnabled", true, c -> c.selectEnabled, (c, v) -> c.selectEnabled = v)
            .add("melodyEnabled", true, c -> c.melodyEnabled, (c, v) -> c.melodyEnabled = v)
            .add("melodySendCoordsOnOpen", false, c -> c.melodySendCoordsOnOpen, (c, v) -> c.melodySendCoordsOnOpen = v)
            .add("melodySendProgress", false, c -> c.melodySendProgress, (c, v) -> c.melodySendProgress = v)
            .add("customGuiEnabled", false, c -> c.customGuiEnabled, (c, v) -> c.customGuiEnabled = v)
            .add("numbersThreeTierReveal", false, c -> c.numbersThreeTierReveal, (c, v) -> c.numbersThreeTierReveal = v)
            .add("autoTerminalsEnabled", false, c -> c.autoTerminalsEnabled, (c, v) -> c.autoTerminalsEnabled = v)
            .add("autoPanesEnabled", false, c -> c.autoPanesEnabled, (c, v) -> c.autoPanesEnabled = v)
            .add("autoRubixEnabled", false, c -> c.autoRubixEnabled, (c, v) -> c.autoRubixEnabled = v)
            .add("autoNumbersEnabled", false, c -> c.autoNumbersEnabled, (c, v) -> c.autoNumbersEnabled = v)
            .add("autoStartsWithEnabled", false, c -> c.autoStartsWithEnabled, (c, v) -> c.autoStartsWithEnabled = v)
            .add("autoSelectEnabled", false, c -> c.autoSelectEnabled, (c, v) -> c.autoSelectEnabled = v)
            .add("autoMelodyEnabled", false, c -> c.autoMelodyEnabled, (c, v) -> c.autoMelodyEnabled = v)
            .add("hideMouseCursor", false, c -> c.hideMouseCursor, (c, v) -> c.hideMouseCursor = v)
            .add("autoStreamSafe", false, c -> c.autoStreamSafe, (c, v) -> c.autoStreamSafe = v)
            .add("queueTerms", false, c -> c.queueTerms, (c, v) -> c.queueTerms = v)
            .add("cameraDrift", false, c -> c.cameraDrift, (c, v) -> c.cameraDrift = v)
            .add("noFirstClickDelayMelody", false, c -> c.noFirstClickDelayMelody, (c, v) -> c.noFirstClickDelayMelody = v)
            .add("burstFinish", false, c -> c.burstFinish, (c, v) -> c.burstFinish = v)
            .add("burstMode", false, c -> c.burstMode, (c, v) -> c.burstMode = v)
            .add("blockInputWhileAutoClicking", true, c -> c.blockInputWhileAutoClicking, (c, v) -> c.blockInputWhileAutoClicking = v)
            .add("announceCompletionTime", true, c -> c.announceCompletionTime, (c, v) -> c.announceCompletionTime = v)
            .add("hoverTerminalsEnabled", false, c -> c.hoverTerminalsEnabled, (c, v) -> c.hoverTerminalsEnabled = v)
            .add("holdToClickEnabled", false, c -> c.holdToClickEnabled, (c, v) -> c.holdToClickEnabled = v);

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new TerminalSolverConfig();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            TerminalSolverConfig cfg = new TerminalSolverConfig();
            BOOLS.load(cfg, obj);
            cfg.melodyProgressMessage = obj.has("melodyProgressMessage") && obj.get("melodyProgressMessage").isJsonPrimitive()
                    ? obj.get("melodyProgressMessage").getAsString() : DEFAULT_PROGRESS_MESSAGE;
            cfg.scale = clampScale(ConfigJson.getFloat(obj, "scale", 1.0f));
            cfg.autoClickMinDelayMs = clampAutoClickDelay(ConfigJson.getInt(obj, "autoClickMinDelayMs", 120));
            cfg.autoClickMaxDelayMs = clampAutoClickDelay(ConfigJson.getInt(obj, "autoClickMaxDelayMs", 160));
            // Same min <= max invariant the setters enforce (a hand-edited file could otherwise load min > max).
            cfg.firstClickDelayMs = clamp(ConfigJson.getInt(obj, "firstClickDelayMs", 150), MIN_FIRST_CLICK_DELAY_MS, MAX_FIRST_CLICK_DELAY_MS);
            cfg.burstSize = clamp(ConfigJson.getInt(obj, "burstSize", DEFAULT_BURST_SIZE), 1, MAX_BURST_SIZE);
            cfg.burstClicks = clamp(ConfigJson.getInt(obj, "burstClicks", DEFAULT_BURST_SIZE), 1, MAX_BURST_SIZE);
            cfg.burstDelayMs = clamp(ConfigJson.getInt(obj, "burstDelayMs", 0), 0, MAX_BURST_DELAY_MS);
            cfg.cursorReactionMs = clamp(ConfigJson.getInt(obj, "cursorReactionMs", 130), MIN_CURSOR_REACTION_MS, MAX_CURSOR_REACTION_MS);
            cfg.cursorMissChance = clamp(ConfigJson.getInt(obj, "cursorMissChance", 6), 0, MAX_CURSOR_MISS_CHANCE);
            cfg.cursorOvershootChance = clamp(ConfigJson.getInt(obj, "cursorOvershootChance", 18), 0, MAX_CURSOR_OVERSHOOT_CHANCE);
            if (cfg.autoClickMaxDelayMs < cfg.autoClickMinDelayMs) {
                cfg.autoClickMaxDelayMs = cfg.autoClickMinDelayMs;
            }
            int lookahead = ConfigJson.getInt(obj, "melodyLookaheadClicks", 0);
            // "...Version" keys are file-format numbers (testkit 310 leaves them alone); the older "...Format" key still counts.
            if (Math.max(ConfigJson.getInt(obj, "melodyLookaheadVersion", 1), ConfigJson.getInt(obj, "melodyLookaheadFormat", 1))
                    < MELODY_LOOKAHEAD_FORMAT) {
                // Old meaning: total clicks in the burst, the proper one included (1 and 0 both meant no burst).
                lookahead = Math.max(0, lookahead - 1);
            }
            cfg.melodyLookaheadClicks = clampMelodyLookahead(lookahead);
            cfg.autoClickOrder = ConfigJson.getEnum(obj, "autoClickOrder", ClickOrder.class, ClickOrder.FIRST);
            cfg.melodySkipMode = ConfigJson.getEnum(obj, "melodySkipMode", MelodySkipMode.class, MelodySkipMode.EDGES);
            cfg.hoverDelayMs = clampHoverDelay(ConfigJson.getInt(obj, "hoverDelayMs", 100));
            cfg.hoverJitterMs = clampHoverJitter(ConfigJson.getInt(obj, "hoverJitterMs", 0));
            cfg.hoverMelodyEnabled = Math.max(ConfigJson.getInt(obj, "hoverMelodyVersion", 1), ConfigJson.getInt(obj, "hoverMelodyFormat", 1))
                    < HOVER_MELODY_FORMAT
                    || ConfigJson.getBool(obj, "hoverMelodyEnabled", true);
            cfg.holdToClickFirstDelayMs = clampHoldFirstDelay(ConfigJson.getInt(obj, "holdToClickFirstDelayMs", 250));
            cfg.holdToClickRepeatMs = clampHoldRepeat(ConfigJson.getInt(obj, "holdToClickRepeatMs", 75));
            cfg.fakeCursorSpeed = clampFakeCursorSpeed(ConfigJson.getInt(obj, "fakeCursorSpeed", 100));
            for (OverlayColor c : OverlayColor.values()) {
                cfg.overlayColors.put(c, c.sanitize(ConfigJson.getInt(obj, c.key(), c.defaultArgb())));
            }
            instance = cfg;
            if (ConfigJson.getInt(obj, "burstSize", 0) > MAX_BURST_SIZE || ConfigJson.getInt(obj, "burstClicks", 0) > MAX_BURST_SIZE) cfg.save();
        } catch (Exception e) {
            instance = new TerminalSolverConfig();
        }
    }

    public void save() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            JsonObject obj = new JsonObject();
            BOOLS.save(this, obj);
            obj.addProperty("melodyProgressMessage", melodyProgressMessage);
            obj.addProperty("scale", scale);
            obj.addProperty("autoClickMinDelayMs", autoClickMinDelayMs);
            obj.addProperty("autoClickMaxDelayMs", autoClickMaxDelayMs);
            obj.addProperty("firstClickDelayMs", firstClickDelayMs);
            obj.addProperty("burstSize", burstSize);
            obj.addProperty("burstClicks", burstClicks);
            obj.addProperty("burstDelayMs", burstDelayMs);
            obj.addProperty("cursorReactionMs", cursorReactionMs);
            obj.addProperty("cursorMissChance", cursorMissChance);
            obj.addProperty("cursorOvershootChance", cursorOvershootChance);
            obj.addProperty("melodyLookaheadClicks", melodyLookaheadClicks);
            obj.addProperty("melodyLookaheadVersion", MELODY_LOOKAHEAD_FORMAT);
            obj.addProperty("melodySkipMode", melodySkipMode.name());
            obj.addProperty("autoClickOrder", autoClickOrder.name());
            obj.addProperty("hoverDelayMs", hoverDelayMs);
            obj.addProperty("hoverJitterMs", hoverJitterMs);
            obj.addProperty("hoverMelodyEnabled", hoverMelodyEnabled);
            obj.addProperty("hoverMelodyVersion", HOVER_MELODY_FORMAT);
            obj.addProperty("holdToClickFirstDelayMs", holdToClickFirstDelayMs);
            obj.addProperty("holdToClickRepeatMs", holdToClickRepeatMs);
            obj.addProperty("fakeCursorSpeed", fakeCursorSpeed);
            for (OverlayColor c : OverlayColor.values()) {
                obj.addProperty(c.key(), getOverlayColor(c));
            }
            Files.writeString(CONFIG_PATH, GSON.toJson(obj), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
    }

    private static float clampScale(float value) { return Math.max(MIN_SCALE, Math.min(MAX_SCALE, value)); }

    private static int clampAutoClickDelay(int value) {
        return Math.max(MIN_AUTO_CLICK_DELAY_MS, Math.min(MAX_AUTO_CLICK_DELAY_MS, value));
    }

    private static int clampMelodyLookahead(int value) {
        return Math.max(MIN_MELODY_LOOKAHEAD, Math.min(MAX_MELODY_LOOKAHEAD, value));
    }

    private static int clampHoldFirstDelay(int value) {
        return Math.max(MIN_HOLD_FIRST_DELAY_MS, Math.min(MAX_HOLD_FIRST_DELAY_MS, value));
    }

    private static int clampHoldRepeat(int value) { return Math.max(MIN_HOLD_REPEAT_MS, Math.min(MAX_HOLD_REPEAT_MS, value)); }

    private static int clamp(int value, int min, int max) { return Math.max(min, Math.min(max, value)); }

    private static int clampFakeCursorSpeed(int value) {
        return Math.max(MIN_FAKE_CURSOR_SPEED, Math.min(MAX_FAKE_CURSOR_SPEED, value));
    }

    private static int clampHoverDelay(int value) { return Math.max(MIN_HOVER_DELAY_MS, Math.min(MAX_HOVER_DELAY_MS, value)); }

    private static int clampHoverJitter(int value) { return Math.max(MIN_HOVER_JITTER_MS, Math.min(MAX_HOVER_JITTER_MS, value)); }

    public boolean isEnabled() { return enabled && com.killer560.hub.util.SkyblockGate.allows(); }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public float getScale() { return scale; }

    public void setScale(float scale) { this.scale = clampScale(scale); }

    public boolean isPanesEnabled() { return panesEnabled; }

    public void setPanesEnabled(boolean panesEnabled) { this.panesEnabled = panesEnabled; }

    public boolean isRubixEnabled() { return rubixEnabled; }

    public void setRubixEnabled(boolean rubixEnabled) { this.rubixEnabled = rubixEnabled; }

    public boolean isNumbersEnabled() { return numbersEnabled; }

    public void setNumbersEnabled(boolean numbersEnabled) { this.numbersEnabled = numbersEnabled; }

    public boolean isStartsWithEnabled() { return startsWithEnabled; }

    public void setStartsWithEnabled(boolean startsWithEnabled) { this.startsWithEnabled = startsWithEnabled; }

    public boolean isSelectEnabled() { return selectEnabled; }

    public void setSelectEnabled(boolean selectEnabled) { this.selectEnabled = selectEnabled; }

    public boolean isMelodyEnabled() { return melodyEnabled; }

    public void setMelodyEnabled(boolean melodyEnabled) { this.melodyEnabled = melodyEnabled; }

    public boolean isMelodySendCoordsOnOpen() { return melodySendCoordsOnOpen; }

    public boolean isMelodySendProgress() { return melodySendProgress; }

    public String getMelodyProgressMessage() { return melodyProgressMessage; }

    public void setMelodyProgressMessage(String v) { this.melodyProgressMessage = v == null ? "" : v; }

    /** The party line: template with {done}, {rows}, {pct} filled in; control chars become spaces, leading slashes
     *  dropped, length capped to fit "pc " in 256 chars; a blank template means the default. */
    public String progressLine(int done, int rows, int pct) {
        String t = melodyProgressMessage == null ? "" : melodyProgressMessage.replaceAll("\\p{Cntrl}+", " ").strip();
        while (t.startsWith("/")) t = t.substring(1).stripLeading();
        if (t.isEmpty()) t = DEFAULT_PROGRESS_MESSAGE;
        t = t.replace("{done}", Integer.toString(done)).replace("{rows}", Integer.toString(rows)).replace("{pct}", Integer.toString(pct));
        return t.length() > 250 ? t.substring(0, 250) : t;
    }

    public void setMelodySendProgress(boolean v) { this.melodySendProgress = v; }

    public void setMelodySendCoordsOnOpen(boolean melodySendCoordsOnOpen) {
        this.melodySendCoordsOnOpen = melodySendCoordsOnOpen;
    }

    public boolean isCustomGuiEnabled() { return customGuiEnabled && com.killer560.hub.util.SkyblockGate.allows(); }

    public void setCustomGuiEnabled(boolean customGuiEnabled) { this.customGuiEnabled = customGuiEnabled; }

    public boolean isNumbersThreeTierReveal() { return numbersThreeTierReveal; }

    public void setNumbersThreeTierReveal(boolean numbersThreeTierReveal) {
        this.numbersThreeTierReveal = numbersThreeTierReveal;
    }

    /** Cheat-gated: a macro must not run in legit even from a config copied over from a cheat install. */
    public boolean isAutoTerminalsEnabled() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && autoTerminalsEnabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setAutoTerminalsEnabled(boolean autoTerminalsEnabled) { this.autoTerminalsEnabled = autoTerminalsEnabled; }

    public boolean isAutoPanesEnabled() { return autoPanesEnabled; }

    public void setAutoPanesEnabled(boolean autoPanesEnabled) { this.autoPanesEnabled = autoPanesEnabled; }

    public boolean isAutoRubixEnabled() { return autoRubixEnabled; }

    public void setAutoRubixEnabled(boolean autoRubixEnabled) { this.autoRubixEnabled = autoRubixEnabled; }

    public boolean isAutoNumbersEnabled() { return autoNumbersEnabled; }

    public void setAutoNumbersEnabled(boolean autoNumbersEnabled) { this.autoNumbersEnabled = autoNumbersEnabled; }

    public boolean isAutoStartsWithEnabled() { return autoStartsWithEnabled; }

    public void setAutoStartsWithEnabled(boolean autoStartsWithEnabled) { this.autoStartsWithEnabled = autoStartsWithEnabled; }

    public boolean isAutoSelectEnabled() { return autoSelectEnabled; }

    public void setAutoSelectEnabled(boolean autoSelectEnabled) { this.autoSelectEnabled = autoSelectEnabled; }

    public boolean isAutoMelodyEnabled() { return autoMelodyEnabled; }

    public void setAutoMelodyEnabled(boolean autoMelodyEnabled) { this.autoMelodyEnabled = autoMelodyEnabled; }

    public int getAutoClickMinDelayMs() { return autoClickMinDelayMs; }

    /** Keeps min &lt;= max by clamping the other bound too if this push would cross it. */
    public void setAutoClickMinDelayMs(int autoClickMinDelayMs) {
        this.autoClickMinDelayMs = clampAutoClickDelay(autoClickMinDelayMs);
        if (this.autoClickMinDelayMs > this.autoClickMaxDelayMs) {
            this.autoClickMaxDelayMs = this.autoClickMinDelayMs;
        }
    }

    public int getAutoClickMaxDelayMs() { return autoClickMaxDelayMs; }

    public void setAutoClickMaxDelayMs(int autoClickMaxDelayMs) {
        this.autoClickMaxDelayMs = clampAutoClickDelay(autoClickMaxDelayMs);
        if (this.autoClickMaxDelayMs < this.autoClickMinDelayMs) {
            this.autoClickMinDelayMs = this.autoClickMaxDelayMs;
        }
    }

    /** @return a fresh random delay in [min, max], rolled once per click. */
    public int rollAutoClickDelayMs() {
        if (autoClickMinDelayMs >= autoClickMaxDelayMs) return autoClickMinDelayMs;
        return autoClickMinDelayMs + RANDOM.nextInt(autoClickMaxDelayMs - autoClickMinDelayMs + 1);
    }

    public boolean isHideMouseCursor() { return hideMouseCursor; }

    public void setHideMouseCursor(boolean hideMouseCursor) { this.hideMouseCursor = hideMouseCursor; }

    /** Stream Safe: Auto Terminals clicks through the drawn human cursor (see {@link #autoStreamSafe}). */
    public boolean isAutoStreamSafe() { return autoStreamSafe; }

    public ClickOrder getAutoClickOrder() { return autoClickOrder; }

    public void setAutoClickOrder(ClickOrder autoClickOrder) { this.autoClickOrder = autoClickOrder; }

    public boolean isQueueTerms() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && queueTerms && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean isQueueTermsRaw() { return queueTerms; }

    public void setQueueTerms(boolean queueTerms) { this.queueTerms = queueTerms; }

    public void setAutoStreamSafe(boolean autoStreamSafe) { this.autoStreamSafe = autoStreamSafe; }

    public int getFirstClickDelayMs() { return firstClickDelayMs; }

    public boolean isNoFirstClickDelayMelody() { return noFirstClickDelayMelody; }

    public void setNoFirstClickDelayMelody(boolean v) { this.noFirstClickDelayMelody = v; }

    public boolean isBurstFinish() { return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && burstFinish; }

    public boolean isBurstFinishRaw() { return burstFinish; }

    public void setBurstFinish(boolean burstFinish) { this.burstFinish = burstFinish; }

    public boolean isCameraDrift() { return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && cameraDrift; }

    public boolean isCameraDriftRaw() { return cameraDrift; }

    public void setCameraDrift(boolean cameraDrift) { this.cameraDrift = cameraDrift; }

    public int getBurstSize() { return burstSize; }

    public void setBurstSize(int size) { this.burstSize = clamp(size, 1, MAX_BURST_SIZE); }

    /** Mode: Burst in force (cheat build only). */
    public boolean isBurstMode() { return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && burstMode; }

    public boolean isBurstModeRaw() { return burstMode; }

    public void setBurstMode(boolean burstMode) { this.burstMode = burstMode; }

    public int getBurstClicks() { return burstClicks; }

    public void setBurstClicks(int clicks) { this.burstClicks = clamp(clicks, 1, MAX_BURST_SIZE); }

    public int getBurstDelayMs() { return burstDelayMs; }

    public void setBurstDelayMs(int ms) { this.burstDelayMs = clamp(ms, 0, MAX_BURST_DELAY_MS); }

    public void setFirstClickDelayMs(int ms) {
        this.firstClickDelayMs = clamp(ms, MIN_FIRST_CLICK_DELAY_MS, MAX_FIRST_CLICK_DELAY_MS);
    }

    public int getCursorReactionMs() { return cursorReactionMs; }

    public void setCursorReactionMs(int ms) { this.cursorReactionMs = clamp(ms, MIN_CURSOR_REACTION_MS, MAX_CURSOR_REACTION_MS); }

    public int getCursorMissChance() { return cursorMissChance; }

    public void setCursorMissChance(int percent) { this.cursorMissChance = clamp(percent, 0, MAX_CURSOR_MISS_CHANCE); }

    public int getCursorOvershootChance() { return cursorOvershootChance; }

    public void setCursorOvershootChance(int percent) {
        this.cursorOvershootChance = clamp(percent, 0, MAX_CURSOR_OVERSHOOT_CHANCE);
    }

    public boolean isBlockInputWhileAutoClicking() { return blockInputWhileAutoClicking; }

    public void setBlockInputWhileAutoClicking(boolean blockInputWhileAutoClicking) {
        this.blockInputWhileAutoClicking = blockInputWhileAutoClicking;
    }

    public int getMelodyLookaheadClicks() { return melodyLookaheadClicks; }

    public void setMelodyLookaheadClicks(int melodyLookaheadClicks) {
        this.melodyLookaheadClicks = clampMelodyLookahead(melodyLookaheadClicks);
    }

    public MelodySkipMode getMelodySkipMode() { return melodySkipMode; }

    public void setMelodySkipMode(MelodySkipMode melodySkipMode) {
        this.melodySkipMode = melodySkipMode != null ? melodySkipMode : MelodySkipMode.EDGES;
    }

    /** Cheat-gated like {@link #isAutoTerminalsEnabled()}. Runs on its own switch: the solving it clicks from runs while
     *  it is on ({@link #isMachineryOn}); the solver's drawing stays under the solver's switch. */
    public boolean isHoverTerminalsEnabled() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && hoverTerminalsEnabled
                && com.killer560.hub.util.SkyblockGate.allows();
    }

    /** The terminal tracking and solving runs when the Terminal Solver, Auto Terminals, Hover Terminals or Queue Terms is on. */
    public boolean isMachineryOn() {
        return isEnabled() || isAutoTerminalsEnabled() || isHoverTerminalsEnabled() || isQueueTerms();
    }

    /** The raw toggle, ignoring every gate: the settings button must read ON off-Skyblock. */
    public boolean isHoverTerminalsEnabledRaw() { return hoverTerminalsEnabled; }

    public void setHoverTerminalsEnabled(boolean hoverTerminalsEnabled) { this.hoverTerminalsEnabled = hoverTerminalsEnabled; }

    public int getHoverDelayMs() { return hoverDelayMs; }

    public void setHoverDelayMs(int hoverDelayMs) { this.hoverDelayMs = clampHoverDelay(hoverDelayMs); }

    public int getHoverJitterMs() { return hoverJitterMs; }

    public void setHoverJitterMs(int hoverJitterMs) { this.hoverJitterMs = clampHoverJitter(hoverJitterMs); }

    public boolean isHoverMelodyEnabled() { return hoverMelodyEnabled; }

    public void setHoverMelodyEnabled(boolean hoverMelodyEnabled) { this.hoverMelodyEnabled = hoverMelodyEnabled; }

    /** Hold To Click (legit too): only repeats the player's held click on the slot under the cursor when the solver marks
     *  it correct. Needs the Terminal Solver on and Skyblock. */
    public boolean isHoldToClickEnabled() {
        return holdToClickEnabled && isEnabled() && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean isHoldToClickEnabledRaw() { return holdToClickEnabled; }

    public void setHoldToClickEnabled(boolean holdToClickEnabled) { this.holdToClickEnabled = holdToClickEnabled; }

    public int getHoldToClickFirstDelayMs() { return holdToClickFirstDelayMs; }

    public void setHoldToClickFirstDelayMs(int ms) { this.holdToClickFirstDelayMs = clampHoldFirstDelay(ms); }

    public int getHoldToClickRepeatMs() { return holdToClickRepeatMs; }

    public void setHoldToClickRepeatMs(int ms) { this.holdToClickRepeatMs = clampHoldRepeat(ms); }

    public int getFakeCursorSpeed() { return fakeCursorSpeed; }

    public void setFakeCursorSpeed(int percent) { this.fakeCursorSpeed = clampFakeCursorSpeed(percent); }

    /** @return the live sanitized ARGB for {@code key}, or the default if missing. */
    public int getOverlayColor(OverlayColor key) {
        if (key == null) return 0xFFFFFFFF;
        Integer v = overlayColors.get(key);
        return v == null ? key.defaultArgb() : v;
    }

    public void setOverlayColor(OverlayColor key, int argb) {
        if (key != null) {
            overlayColors.put(key, key.sanitize(argb));
        }
    }

    /** "Reset Colors": callers still have to {@link #save()}. */
    public void resetOverlayColors() {
        for (OverlayColor c : OverlayColor.values()) {
            overlayColors.put(c, c.defaultArgb());
        }
    }

    /** @return true if every overlay color is its default (drives the Reset button look). */
    public boolean isOverlayColorsDefault() {
        for (OverlayColor c : OverlayColor.values()) {
            if (getOverlayColor(c) != c.defaultArgb()) return false;
        }
        return true;
    }

    /** As drawn: a color still on its stock amber follows the menu theme. */
    public static int color(OverlayColor key) {
        int c = getInstance().getOverlayColor(key);
        int amber = OverlayColor.PANES.defaultArgb();
        return key.defaultArgb() == amber ? com.killer560.hub.gui.ThemeAccent.orDefault(c, amber) : c;
    }
}
