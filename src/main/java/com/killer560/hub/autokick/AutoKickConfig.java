package com.killer560.hub.autokick;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.killer560.hub.util.BoolFields;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.SkyblockGate;
import java.nio.file.Path;
import java.util.EnumMap;

/**
 * Persisted Auto Kick settings, see {@link AutoKickFeature}. Each floor's number is the slowest timed completion a Party
 * Finder joiner may have (30 s to 4 min, F7 6, M7 7); a floor ships at the top of its range and the master switch is off.
 * Per-floor keys ("target.F1" ...) are separate JSON entries; an old file's 0 reads as the top of the range.
 */
public final class AutoKickConfig {

    /** Every floor's slider starts here. */
    public static final int MIN_TARGET_SECONDS = 30;
    /** The floor sliders move in steps of this many seconds. */
    public static final int SLIDER_STEP_SECONDS = 5;

    /** F1-F7 and Master Mode M1-M7 - the tokens {@code DungeonState#getFloor()} returns ("F7" / "M7"). */
    public enum Floor {
        F1("F1", "Floor 1", 240), F2("F2", "Floor 2", 240), F3("F3", "Floor 3", 240), F4("F4", "Floor 4", 240),
        F5("F5", "Floor 5", 240), F6("F6", "Floor 6", 240), F7("F7", "Floor 7", 360),
        M1("M1", "Master 1", 240), M2("M2", "Master 2", 240), M3("M3", "Master 3", 240), M4("M4", "Master 4", 240),
        M5("M5", "Master 5", 240), M6("M6", "Master 6", 240), M7("M7", "Master 7", 420);

        private final String raw;
        private final String label;
        private final int maxSeconds;

        Floor(String raw, String label, int maxSeconds) {
            this.raw = raw;
            this.label = label;
            this.maxSeconds = maxSeconds;
        }

        public String label() {
            return label;
        }

        /** The top of this floor's slider: 4 min, F7 6 min, M7 7 min. */
        public int maxSeconds() {
            return maxSeconds;
        }

        public boolean master() {
            return raw.charAt(0) == 'M';
        }

        /** 1-7. */
        public int number() {
            return raw.charAt(1) - '0';
        }

        String key() {
            return "target." + raw;
        }

        /** The JSON key of this floor's own on/off ("judge.F1" ... "judge.M7"). */
        String judgeKey() {
            return "judge." + raw;
        }

        /** @return the {@link Floor} for {@code DungeonState.getFloor()}'s token, or null (Entrance, unknown). */
        public static Floor fromRaw(String raw) {
            if (raw == null) {
                return null;
            }
            for (Floor f : values()) {
                if (f.raw.equalsIgnoreCase(raw)) {
                    return f;
                }
            }
            return null;
        }
    }

    /** What a joiner can be asked for besides the floor time: the least that is enough, 0 for anyone. */
    public enum Need {
        CATACOMBS("Catacombs Level", 60, 1), CLASS("Class Level", 50, 1),
        SECRETS("Secrets Per Run", 20, 1), RUNS("Runs On The Floor", 500, 10);

        private final String label;
        private final int max;
        private final int step;

        Need(String label, int max, int step) {
            this.label = label;
            this.max = max;
            this.step = step;
        }

        public String label() {
            return label;
        }

        public int max() {
            return max;
        }

        /** The slider moves in steps of this much. */
        public int step() {
            return step;
        }
    }

    /** Which of a joiner's times is judged. */
    public enum TimeMode {
        /** His S+ personal best only - the behavior before this setting existed, and the default. */
        S_PLUS("S+"),
        /** His S personal best only. */
        S("S"),
        /** S+ when he has one, otherwise S - the Party Finder overlay's "Both", without its any-score fallback. */
        S_PLUS_ELSE_S("S+ else S");

        private final String label;

        TimeMode(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** Where the floor being queued comes from. */
    public enum FloorSource {
        /** The floor he last queued in Party Finder - Party Finder only, never /joininstance
         *  ({@link QueuedFloorDetector}); Last Run until he has queued something since the game started. Default. */
        DETECT("Detect Queued"),
        /** The floor of the last run he was in. */
        LAST_RUN("Last Run"),
        /** The Fixed Floor setting. */
        FIXED("Fixed");

        private final String label;

        FloorSource(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-autokick.json");

    /** The longest Needed Item. */
    public static final int MAX_ITEM = 40;

    private static final BoolFields<AutoKickConfig> BOOLS = new BoolFields<AutoKickConfig>()
            .add("judgeTime", true, c -> c.judgeTime, (c, v) -> c.judgeTime = v)
            .add("friendsPass", false, c -> c.friendsPass, (c, v) -> c.friendsPass = v)
            .add("tellWhy", false, c -> c.tellWhy, (c, v) -> c.tellWhy = v);

    private static AutoKickConfig instance;

    private boolean enabled = false;
    private TimeMode timeMode = TimeMode.S_PLUS;
    private FloorSource floorSource = FloorSource.DETECT;
    /** The floor used when {@link #floorSource} is FIXED (the JSON key "queueFloor", kept for old files). */
    private Floor queueFloor = Floor.F7;
    private final EnumMap<Floor, Integer> targetSeconds = new EnumMap<>(Floor.class);
    /** Each floor's own on/off. OFF: Auto Kick never judges or kicks anyone for that floor. Every floor defaults ON, so an
     *  older file behaves as before. */
    private final EnumMap<Floor, Boolean> floorEnabled = new EnumMap<>(Floor.class);
    /** On by default: before the other requirements existed the floor time was the only one. */
    private boolean judgeTime = true;
    private boolean friendsPass;
    private boolean tellWhy;
    private final EnumMap<Need, Integer> needs = new EnumMap<>(Need.class);
    /** Part of a SkyBlock item's name, "" for none. */
    private String neededItem = "";

    private AutoKickConfig() {
        for (Floor f : Floor.values()) {
            targetSeconds.put(f, f.maxSeconds());
            floorEnabled.put(f, true);
        }
    }

    public static AutoKickConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        AutoKickConfig cfg = new AutoKickConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            cfg.timeMode = ConfigJson.getEnum(obj, "timeMode", TimeMode.class, TimeMode.S_PLUS);
            Floor fixed = Floor.fromRaw(ConfigJson.getString(obj, "queueFloor", ""));
            cfg.queueFloor = fixed == null ? Floor.F7 : fixed;
            // A file from before Floor Source: a chosen Queue Floor meant Fixed, "" (Last Run) becomes Detect,
            // which itself falls back to the last run until something is queued.
            cfg.floorSource = obj.has("floorSource")
                    ? ConfigJson.getEnum(obj, "floorSource", FloorSource.class, FloorSource.DETECT)
                    : fixed != null ? FloorSource.FIXED : FloorSource.DETECT;
            for (Floor f : Floor.values()) {
                cfg.setTargetSeconds(f, ConfigJson.getInt(obj, f.key(), 0));
                cfg.setFloorEnabled(f, ConfigJson.getBool(obj, f.judgeKey(), true));
            }
            BOOLS.load(cfg, obj);
            for (Need n : Need.values()) {
                cfg.setNeed(n, ConfigJson.getInt(obj, "need." + n.name(), 0));
            }
            cfg.setNeededItem(ConfigJson.getString(obj, "neededItem", ""));
        }
        instance = cfg;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("timeMode", timeMode.name());
        obj.addProperty("floorSource", floorSource.name());
        obj.addProperty("queueFloor", queueFloor.name());
        for (Floor f : Floor.values()) {
            obj.addProperty(f.key(), getTargetSeconds(f));
            obj.addProperty(f.judgeKey(), isFloorEnabled(f));
        }
        BOOLS.save(this, obj);
        for (Need n : Need.values()) {
            obj.addProperty("need." + n.name(), getNeed(n));
        }
        obj.addProperty("neededItem", neededItem);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    /** Gated like every other feature getter - off outside Skyblock while "Skyblock Only" is on. */
    public boolean isEnabled() {
        return enabled && SkyblockGate.allows();
    }

    public boolean isEnabledRaw() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public TimeMode getTimeMode() {
        return timeMode;
    }

    public void setTimeMode(TimeMode timeMode) {
        this.timeMode = timeMode == null ? TimeMode.S_PLUS : timeMode;
    }

    public FloorSource getFloorSource() {
        return floorSource;
    }

    public void setFloorSource(FloorSource floorSource) {
        this.floorSource = floorSource == null ? FloorSource.DETECT : floorSource;
    }

    /** The Fixed Floor (used when the Floor Source is Fixed). Never null. */
    public Floor getQueueFloor() {
        return queueFloor;
    }

    /** Sets the Fixed Floor and the source to Fixed, as choosing a Queue Floor always meant; null (the old "Last Run"
     *  choice) switches the source to Last Run and keeps the floor. */
    public void setQueueFloor(Floor floor) {
        if (floor == null) {
            floorSource = FloorSource.LAST_RUN;
        } else {
            queueFloor = floor;
            floorSource = FloorSource.FIXED;
        }
    }

    /** Whether Auto Kick judges joiners for {@code floor} at all (its own switch beside its slider). */
    public boolean isFloorEnabled(Floor floor) {
        return floor != null && floorEnabled.getOrDefault(floor, true);
    }

    public void setFloorEnabled(Floor floor, boolean on) {
        if (floor != null) {
            floorEnabled.put(floor, on);
        }
    }

    /** The slowest personal best (of the Time Mode's kind) a joiner may have on {@code floor}, in seconds. */
    public int getTargetSeconds(Floor floor) {
        return floor == null ? 0 : targetSeconds.getOrDefault(floor, floor.maxSeconds());
    }

    /** Whether a joiner's time on the floor is judged at all. */
    public boolean isJudgeTime() {
        return judgeTime;
    }

    public void setJudgeTime(boolean on) {
        judgeTime = on;
    }

    /** Whether players on the friends list are never judged. */
    public boolean isFriendsPass() {
        return friendsPass;
    }

    public void setFriendsPass(boolean on) {
        friendsPass = on;
    }

    /** Whether party chat says why before a kick. */
    public boolean isTellWhy() {
        return tellWhy;
    }

    public void setTellWhy(boolean on) {
        tellWhy = on;
    }

    /** Whether judging a joiner takes their Party Finder numbers. */
    boolean needsStats() {
        return judgeTime || getNeed(Need.CATACOMBS) > 0 || getNeed(Need.SECRETS) > 0;
    }

    /** Whether judging a joiner takes their whole profile. */
    boolean needsProfile() {
        return getNeed(Need.RUNS) > 0 || !neededItem.isEmpty();
    }

    /** The least of {@code need} a joiner must have, 0 when nobody is asked for it. */
    public int getNeed(Need need) {
        return needs.getOrDefault(need, 0);
    }

    public void setNeed(Need need, int value) {
        needs.put(need, Math.max(0, Math.min(need.max(), value)));
    }

    /** Part of the name of a SkyBlock item a joiner must have, "" for none. */
    public String getNeededItem() {
        return neededItem;
    }

    public void setNeededItem(String item) {
        String s = item == null ? "" : item.strip();
        neededItem = s.length() > MAX_ITEM ? s.substring(0, MAX_ITEM) : s;
    }

    /** Clamped into the floor's range; 0 (an old file's "disabled") is the top of it. */
    public void setTargetSeconds(Floor floor, int seconds) {
        if (floor != null) {
            int v = seconds <= 0 ? floor.maxSeconds() : seconds;
            targetSeconds.put(floor, Math.max(MIN_TARGET_SECONDS, Math.min(floor.maxSeconds(), v)));
        }
    }
}
