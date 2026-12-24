package com.killer560.hub.autosecret;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;

/**
 * Persisted Auto Secret settings - see {@link AutoSecretFeature}. Cheat build only. Whether Auto Secret is RUNNING is
 * not a setting: it is off at every start and is switched on per run, by its key or the tab's button.
 */
public final class AutoSecretConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-autosecret.json");

    public static final int MIN_PUZZLE_WAIT_S = 0;
    public static final int MAX_PUZZLE_WAIT_S = 120;
    /** Hide When Low's two sliders, in percent of max health (killer560 2026-11-29: Wait Until "from 20% to 100%"). */
    public static final int MIN_HIDE_BELOW = 5, MAX_HIDE_BELOW = 90, MIN_HIDE_UNTIL = 20, MAX_HIDE_UNTIL = 100;
    public static final int MIN_STALL_S = 5;
    public static final int MAX_STALL_S = 60;

    private static AutoSecretConfig instance;

    private int toggleKey = KeyUtil.NONE;
    /**
     * Allow Insta Clearing: the Autopilot planner may count a room's first entry by etherwarp as clearing it outright
     * (Autopilot.instaSavings). Never a blood rush room or a key room.
     */
    private boolean instaClear = true;
    /**
     * Intentionally Insta Clear Bad Rooms (default OFF): before the Mode's work, every bad room ({@link BadRooms})
     * that can still be insta cleared goes first. Needs Allow Insta Clearing.
     */
    private boolean badRoomsInsta = false;
    /**
     * Tic Tac Toe Gaps (default OFF): while the Tic Tac Toe computer's reply is due (about 3 s
     * after each of his squares on Hypixel), go and do near work the tour still has (a room's clear and route, a trap, another
     * puzzle), then come back for the next square.
     */
    private boolean ticTacToeGaps = false;
    /**
     * Leave Puzzle Waits (ac-puzzle-interleave-1129, default OFF): during a wait the Autopilot can measure (Water Board's
     * next lever after the water opened, the Tic Tac Toe computer's reply) it does a nearby room whose visit and trip back
     * fit inside the wait, so the puzzle's next action goes on the tick it would have anyway ({@link PuzzleWaits}).
     * After Water Board's last lever it goes on with the run and comes back for the chest.
     */
    private boolean leavePuzzleWaits = false;
    private boolean predictDoors = false;
    /** Go to Ice Fill early and let Auto Ice Fill do it (only when Auto Ice Fill is on). */
    private boolean iceFillFirst = true;
    /** Start the Quiz first and answer each question the moment it opens, doing other work in between (Auto Quiz on). */
    private boolean quizFirst = true;
    /** Endgame: hand an uncleared room to Auto Clear instead of stopping there (off by default). */
    private boolean autoClearRooms = false;
    /** Endgame: how long to stand in an unfinished puzzle for it to be done before moving on. */
    private int puzzleWaitSeconds = 30;
    /** A route with no node begun for this long is waiting on a walk nobody will make: stopped and moved on from. */
    private int routeStallSeconds = 20;
    private boolean chatFeedback = true;

    // ---- Dungeons Autopilot ----
    /** The one feature's mode. Replaces Run Mode + Room Plan + the three separate starts. */
    public enum Mode {
        /** The planner: the fastest way for this one player to reach score 300. */
        SOLO_300("Solo 300"),
        /** Every mob room cleared first, then the secrets. */
        CLEAR_THEN_SECRET("Clear Then Secret"),
        /** Every room's secrets first, then the rooms left uncleared. */
        SECRET_THEN_CLEAR("Secret Then Clear"),
        /** The planner, going for the party's secrets. */
        PARTY_SECRETS("Party Secrets");

        private final String label;

        Mode(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** What happens before the mode starts: nothing, a rush to the Blood door clearing the rooms on the way, or doors only. */
    public enum BloodRush {
        NONE("None"), CLEAR("Clear"), DOOR("Door");

        private final String label;

        BloodRush(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** The room right before the Blood room (the one whose door opens into it), for secrets. */
    public enum RoomBeforeBlood {
        /** Its secrets are done last (what the planner has always done). */
        SAVE_FOR_LAST("Save For Last"),
        /** Its secrets are left out. */
        SKIP("Skip");

        private final String label;

        RoomBeforeBlood(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    private Mode mode = Mode.SOLO_300;
    private BloodRush bloodRush = BloodRush.NONE;
    private RoomBeforeBlood roomBeforeBlood = RoomBeforeBlood.SAVE_FOR_LAST;
    /** Switch the feature off once the Blood Rush part is done. */
    private boolean disableAfterBloodRush = false;
    /** Clear a room in the same visit before doing its secrets. */
    private boolean clearBeforeSecret = false;

    // ---- Dungeon Autopilot (Auto Secret + Auto Clear + Auto Puzzles under one planner) ----
    /** What the autopilot optimizes for (derived from {@link #getMode()} since apmenu-1121). */
    public enum RunMode {
        SOLO("Solo (300 score)"), PARTY("Party (secrets)");

        private final String label;

        RunMode(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /**
     * The order Auto Secret takes the rooms in. Once only rooms with {@link #SMALL_ROOM_SECRETS} or fewer remain it
     * uses the least total etherwarps whatever is chosen; the room in front of the blood door is always last.
     */
    public enum SecretOrder {
        /** Whatever is fastest: the least travel through every room (keeps its old name for saved files). */
        LEAST_ETHERWARPS("Fastest Time"),
        /** The biggest rooms first (the most secrets left for Auto Secret's own order), nearer first on a tie. */
        LARGEST_TO_SMALLEST("Largest To Smallest"),
        /** The smallest rooms first. */
        SMALLEST_TO_LARGEST("Smallest To Largest"),
        /** The end of every branch of the map first, then back toward the Entrance (AutopilotPlanner.edgesIn). */
        EDGES_IN("Edges In");

        private final String label;

        SecretOrder(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** Once every room left has this many unfound secrets or fewer, the order is Least Etherwarps whatever is chosen. */
    public static final int SMALL_ROOM_SECRETS = 3;

    private SecretOrder secretOrder = SecretOrder.LEAST_ETHERWARPS;

    /**
     * How Auto Secret fits the room clears in with the secrets.
     */
    public enum RoomPlan {
        /** Each room's clear goes in the same visit as its secrets, before or after them by the estimated ticks. */
        FASTEST_TOTAL("Fastest Total"),
        /** Every room's secrets first, then the uncleared rooms nearest first. */
        SECRETS_THEN_CLEARS("Secrets Then Clears");

        private final String label;

        RoomPlan(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    private RoomPlan roomPlan = RoomPlan.FASTEST_TOTAL;
    /** Fastest Total: leave out the secrets an S+ does not need (by the Score Calculator), slowest first. Off by default. */
    private boolean skipUnneededSecrets = false;
    /** Auto Crypt: Solo 300 may take crypts or a prince it has seen when that is the cheapest score still short. */
    private boolean autoCrypt = false;

    private int autopilotKey = KeyUtil.NONE;
    private RunMode runMode = RunMode.SOLO;
    /** Party Inner Loop (party-inner-loop-1129): share the pilot's state with mod teammates who have it on, and plan around theirs. */
    private boolean partyInnerLoop = false;
    /** Turn to look at the wither or blood door on arriving at it. */
    private boolean faceDoorOnArrival = false;
    /** Armed in the green room: etherwarp to the stand by the gate instead of walking (GreenRoomStart). */
    private boolean greenRoomWarp = false;
    /** Switch Dungeons Autopilot on as a dungeon is entered. Off by default. */
    private boolean autoEnable = false;
    /** Hide When Low (HideWhenLow; killer560, 2026-11-29): under hideBelow % health it heals in a safe room until hideUntil %. Off by default. */
    private boolean hideWhenLow = false;
    private int hideBelow = 30;
    private int hideUntil = 80;
    /** Treat puzzles like rooms (only those whose Auto Puzzles auto is on). */
    private boolean doPuzzles = true;
    /** The one Status HUD every auto clear shares (AutoStatusHud, 2026-10-15) - Auto Clear, Auto Secret, Autopilot. */
    private boolean statusHud = true;
    /**
     * The base key pickup range: the game's own (DungeonKeys.DEFAULT_BASE_RANGE). A saved "keyBaseRange" is ignored
     * and no longer written. Only a test sets it, for that session.
     */
    private double keyBaseRange = com.killer560.hub.doorkeys.DungeonKeys.DEFAULT_BASE_RANGE;
    public static final double MIN_KEY_BASE = 0.5;
    public static final double MAX_KEY_BASE = 5.0;

    private AutoSecretConfig() {
    }

    public static AutoSecretConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        AutoSecretConfig cfg = new AutoSecretConfig();
        JsonObject o = ConfigJson.read(CONFIG_PATH);
        if (o != null) {
            cfg.toggleKey = KeyUtil.sanitizeBind(ConfigJson.getInt(o, "toggleKey", cfg.toggleKey));
            cfg.instaClear = ConfigJson.getBool(o, "instaClear", cfg.instaClear);
            cfg.badRoomsInsta = ConfigJson.getBool(o, "badRoomsInsta", cfg.badRoomsInsta);
            cfg.ticTacToeGaps = ConfigJson.getBool(o, "ticTacToeGaps", cfg.ticTacToeGaps);
            cfg.leavePuzzleWaits = ConfigJson.getBool(o, "leavePuzzleWaits", cfg.leavePuzzleWaits);
            cfg.predictDoors = ConfigJson.getBool(o, "predictDoors", cfg.predictDoors);
            cfg.iceFillFirst = ConfigJson.getBool(o, "iceFillFirst", cfg.iceFillFirst);
            cfg.quizFirst = ConfigJson.getBool(o, "quizFirst", cfg.quizFirst);
            cfg.autoClearRooms = ConfigJson.getBool(o, "autoClearRooms", cfg.autoClearRooms);
            cfg.setPuzzleWaitSeconds(ConfigJson.getInt(o, "puzzleWaitSeconds", cfg.puzzleWaitSeconds));
            cfg.setRouteStallSeconds(ConfigJson.getInt(o, "routeStallSeconds", cfg.routeStallSeconds));
            cfg.chatFeedback = ConfigJson.getBool(o, "chatFeedback", cfg.chatFeedback);
            cfg.autopilotKey = KeyUtil.sanitizeBind(ConfigJson.getInt(o, "autopilotKey", cfg.autopilotKey));
            String mode = ConfigJson.getString(o, "runMode", cfg.runMode.name());
            for (RunMode m : RunMode.values()) {
                if (m.name().equals(mode)) {
                    cfg.runMode = m;
                }
            }
            cfg.partyInnerLoop = ConfigJson.getBool(o, "partyInnerLoop", cfg.partyInnerLoop);
            cfg.faceDoorOnArrival = ConfigJson.getBool(o, "faceDoorOnArrival", cfg.faceDoorOnArrival);
            cfg.greenRoomWarp = ConfigJson.getBool(o, "greenRoomWarp", cfg.greenRoomWarp);
            cfg.autoEnable = ConfigJson.getBool(o, "autoEnable", cfg.autoEnable);
            cfg.hideWhenLow = ConfigJson.getBool(o, "hideWhenLow", cfg.hideWhenLow);
            cfg.setHideBelowPercent(ConfigJson.getInt(o, "hideBelow", cfg.hideBelow));
            cfg.setHideUntilPercent(ConfigJson.getInt(o, "hideUntil", cfg.hideUntil));
            String so = ConfigJson.getString(o, "secretOrder", cfg.secretOrder.name());
            for (SecretOrder m : SecretOrder.values()) {
                if (m.name().equals(so)) {
                    cfg.secretOrder = m;
                }
            }
            // Names of an early version: LARGEST_FIRST, FEWEST_WARPS.
            if ("LARGEST_FIRST".equals(so)) {
                cfg.secretOrder = SecretOrder.LARGEST_TO_SMALLEST;
            } else if ("FEWEST_WARPS".equals(so)) {
                cfg.secretOrder = SecretOrder.LEAST_ETHERWARPS;
            }
            String rp = ConfigJson.getString(o, "roomPlan", cfg.roomPlan.name());
            for (RoomPlan m : RoomPlan.values()) {
                if (m.name().equals(rp)) {
                    cfg.roomPlan = m;
                }
            }
            cfg.skipUnneededSecrets = ConfigJson.getBool(o, "skipUnneededSecrets", cfg.skipUnneededSecrets);
            cfg.autoCrypt = ConfigJson.getBool(o, "autoCrypt", cfg.autoCrypt);
            cfg.doPuzzles = ConfigJson.getBool(o, "doPuzzles", cfg.doPuzzles);
            // Legacy key "autopilotHud".
            cfg.statusHud = ConfigJson.getBool(o, "statusHud", ConfigJson.getBool(o, "autopilotHud", cfg.statusHud));
            cfg.roomBeforeBlood = ConfigJson.getEnum(o, "roomBeforeBlood", RoomBeforeBlood.class, cfg.roomBeforeBlood);
            cfg.disableAfterBloodRush = ConfigJson.getBool(o, "disableAfterBloodRush", cfg.disableAfterBloodRush);
            cfg.clearBeforeSecret = ConfigJson.getBool(o, "clearBeforeSecret", cfg.clearBeforeSecret);
        }
        // A file with no "mode" takes it from Run Mode / Room Plan.
        cfg.mode = o != null && o.has("mode") ? ConfigJson.getEnum(o, "mode", Mode.class, cfg.mode)
                : cfg.runMode == RunMode.PARTY ? Mode.PARTY_SECRETS
                : cfg.roomPlan == RoomPlan.SECRETS_THEN_CLEARS ? Mode.SECRET_THEN_CLEAR : Mode.SOLO_300;
        cfg.bloodRush = o != null && o.has("bloodRush") ? ConfigJson.getEnum(o, "bloodRush", BloodRush.class, cfg.bloodRush)
                : migratedBloodRush(o);
        instance = cfg;
    }

    /**
     * Blood Rush for a file from before it existed, from the old Auto Blood Rush / Auto Clear / Blood First switches
     * (doors only gives Door, the split rush gives Clear). Old files are read raw: no other config class is loaded
     * from here. A file that has "bloodRush" never comes here.
     */
    private static BloodRush migratedBloodRush(JsonObject o) {
        JsonObject map = ConfigJson.read(ModPaths.config("killer560smod-livemap.json"));
        JsonObject clear = ConfigJson.read(ModPaths.config("killer560smod-autoclear.json"));
        if ((map != null && ConfigJson.getBool(map, "bloodRushEnabled", false))
                || (clear != null && ConfigJson.getBool(clear, "doorOnly", false))) {
            return BloodRush.DOOR;
        }
        if (clear != null && "BLOOD_RUSH_SPLIT".equals(ConfigJson.getString(clear, "mode", ""))
                || o != null && ConfigJson.getBool(o, "bloodFirst", false)) {
            return BloodRush.CLEAR;
        }
        String sbf = o == null ? "OFF" : ConfigJson.getString(o, "secretBloodFirst", "OFF");
        if (o != null && ConfigJson.getBool(o, "secretBloodFirstOn", !"OFF".equals(sbf) && o.has("secretBloodFirst"))) {
            return "FULL_BLOOD_RUSH".equals(sbf) ? BloodRush.CLEAR : BloodRush.DOOR;
        }
        return BloodRush.NONE;
    }

    /** The first bound of the old start keys (Dungeon Autopilot's, then Auto Secret's), or NONE; for the one key. */
    public int oldStartKey() {
        return autopilotKey != KeyUtil.NONE ? autopilotKey : toggleKey;
    }

    public void save() {
        JsonObject o = new JsonObject();
        o.addProperty("toggleKey", toggleKey);
        o.addProperty("instaClear", instaClear);
        o.addProperty("badRoomsInsta", badRoomsInsta);
        o.addProperty("ticTacToeGaps", ticTacToeGaps);
        o.addProperty("leavePuzzleWaits", leavePuzzleWaits);
        o.addProperty("predictDoors", predictDoors);
        o.addProperty("iceFillFirst", iceFillFirst);
        o.addProperty("quizFirst", quizFirst);
        o.addProperty("autoClearRooms", autoClearRooms);
        o.addProperty("puzzleWaitSeconds", puzzleWaitSeconds);
        o.addProperty("routeStallSeconds", routeStallSeconds);
        o.addProperty("chatFeedback", chatFeedback);
        o.addProperty("autopilotKey", autopilotKey);
        o.addProperty("runMode", getRunMode().name());
        o.addProperty("partyInnerLoop", partyInnerLoop);
        o.addProperty("faceDoorOnArrival", faceDoorOnArrival);
        o.addProperty("greenRoomWarp", greenRoomWarp);
        o.addProperty("autoEnable", autoEnable);
        o.addProperty("hideWhenLow", hideWhenLow);
        o.addProperty("hideBelow", hideBelow);
        o.addProperty("hideUntil", hideUntil);
        o.addProperty("secretOrder", secretOrder.name());
        o.addProperty("roomPlan", getRoomPlan().name());
        o.addProperty("skipUnneededSecrets", skipUnneededSecrets);
        o.addProperty("autoCrypt", autoCrypt);
        o.addProperty("doPuzzles", doPuzzles);
        o.addProperty("statusHud", statusHud);
        o.addProperty("mode", mode.name());
        o.addProperty("bloodRush", bloodRush.name());
        o.addProperty("roomBeforeBlood", roomBeforeBlood.name());
        o.addProperty("disableAfterBloodRush", disableAfterBloodRush);
        o.addProperty("clearBeforeSecret", clearBeforeSecret);
        ConfigJson.write(CONFIG_PATH, o);
    }

    /** The legit jar can never run it, even from a copied cheat-build config. */
    public static boolean allowed() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && com.killer560.hub.util.SkyblockGate.allows();
    }

    /** NONE: the one Dungeons Autopilot key (ModuleKeybinds) starts everything; the saved value only migrates ({@link #oldStartKey}). */
    public int getToggleKey() { return KeyUtil.NONE; }
    public void setToggleKey(int v) { toggleKey = KeyUtil.sanitizeBind(v); }

    public boolean isInstaClear() { return instaClear; }
    public void setInstaClear(boolean v) { instaClear = v; }
    public boolean isBadRoomsInsta() { return badRoomsInsta; }
    public void setBadRoomsInsta(boolean v) { badRoomsInsta = v; }
    public boolean isTicTacToeGaps() { return ticTacToeGaps; }
    public void setTicTacToeGaps(boolean v) { ticTacToeGaps = v; }
    public boolean isLeavePuzzleWaits() { return leavePuzzleWaits; }
    public void setLeavePuzzleWaits(boolean v) { leavePuzzleWaits = v; }

    /** Before ending with nothing left: look behind a door the rooms seen so far prove (livemap/DoorPredictor). */
    public boolean isPredictDoors() { return predictDoors; }
    public void setPredictDoors(boolean v) { predictDoors = v; }

    public boolean isIceFillFirst() { return iceFillFirst; }
    public void setIceFillFirst(boolean v) { iceFillFirst = v; }
    public boolean isQuizFirst() { return quizFirst; }
    public void setQuizFirst(boolean v) { quizFirst = v; }

    /** Always on; the saved key is ignored. */
    public boolean isAutoClearRooms() { return true; }
    public void setAutoClearRooms(boolean v) { autoClearRooms = v; }

    public int getPuzzleWaitSeconds() { return puzzleWaitSeconds; }
    public void setPuzzleWaitSeconds(int v) { puzzleWaitSeconds = Math.max(MIN_PUZZLE_WAIT_S, Math.min(MAX_PUZZLE_WAIT_S, v)); }

    public int getRouteStallSeconds() { return routeStallSeconds; }
    public void setRouteStallSeconds(int v) { routeStallSeconds = Math.max(MIN_STALL_S, Math.min(MAX_STALL_S, v)); }

    public boolean isChatFeedback() { return chatFeedback; }
    public void setChatFeedback(boolean v) { chatFeedback = v; }

    /** NONE (see {@link #getToggleKey}). */
    public int getAutopilotKey() { return KeyUtil.NONE; }
    public void setAutopilotKey(int v) { autopilotKey = KeyUtil.sanitizeBind(v); }

    /** Derived from {@link #getMode()}: Party for Party Secrets. */
    public RunMode getRunMode() { return mode == Mode.PARTY_SECRETS ? RunMode.PARTY : RunMode.SOLO; }
    public void setRunMode(RunMode v) {
        runMode = v == null ? RunMode.SOLO : v;
        if (runMode == RunMode.PARTY) {
            mode = Mode.PARTY_SECRETS;
        } else if (mode == Mode.PARTY_SECRETS) {
            mode = Mode.SOLO_300;
        }
    }

    /** Blood Rush Door or Clear: nothing but the rush runs until the blood door is open (the backstop of the planner). */
    public boolean isBloodRushOn() { return bloodRush != BloodRush.NONE; }
    public boolean isPartyInnerLoop() { return partyInnerLoop; }
    public void setPartyInnerLoop(boolean v) { partyInnerLoop = v; }
    public boolean isFaceDoorOnArrival() { return faceDoorOnArrival; }
    public void setFaceDoorOnArrival(boolean v) { faceDoorOnArrival = v; }
    public boolean isGreenRoomWarp() { return greenRoomWarp; }
    public void setGreenRoomWarp(boolean v) { greenRoomWarp = v; }
    public boolean isAutoEnable() { return autoEnable; }
    public void setAutoEnable(boolean v) { autoEnable = v; }
    public boolean isHideWhenLow() { return hideWhenLow; }
    public void setHideWhenLow(boolean v) { hideWhenLow = v; }
    public int getHideBelowPercent() { return hideBelow; }
    public void setHideBelowPercent(int v) { hideBelow = Math.max(MIN_HIDE_BELOW, Math.min(MAX_HIDE_BELOW, v)); }
    public int getHideUntilPercent() { return hideUntil; }
    public void setHideUntilPercent(int v) { hideUntil = Math.max(MIN_HIDE_UNTIL, Math.min(MAX_HIDE_UNTIL, v)); }

    public SecretOrder getSecretOrder() { return secretOrder; }
    public void setSecretOrder(SecretOrder v) { secretOrder = v == null ? SecretOrder.LEAST_ETHERWARPS : v; }

    /** Derived from {@link #getMode()}: Secrets Then Clears for Secret Then Clear. */
    public RoomPlan getRoomPlan() { return mode == Mode.SECRET_THEN_CLEAR ? RoomPlan.SECRETS_THEN_CLEARS : RoomPlan.FASTEST_TOTAL; }
    public void setRoomPlan(RoomPlan v) { roomPlan = v == null ? RoomPlan.FASTEST_TOTAL : v; }

    public Mode getMode() { return mode; }
    public void setMode(Mode v) { mode = v == null ? Mode.SOLO_300 : v; }
    public BloodRush getBloodRush() { return bloodRush; }
    public void setBloodRush(BloodRush v) { bloodRush = v == null ? BloodRush.NONE : v; }
    public RoomBeforeBlood getRoomBeforeBlood() { return roomBeforeBlood; }
    public void setRoomBeforeBlood(RoomBeforeBlood v) { roomBeforeBlood = v == null ? RoomBeforeBlood.SAVE_FOR_LAST : v; }
    public boolean isDisableAfterBloodRush() { return disableAfterBloodRush; }
    public void setDisableAfterBloodRush(boolean v) { disableAfterBloodRush = v; }
    public boolean isClearBeforeSecret() { return clearBeforeSecret; }
    public void setClearBeforeSecret(boolean v) { clearBeforeSecret = v; }
    /**
     * Every mob room cleared before any secrets (the planner's clears-only phase): the Clear Then Secret mode only.
     * A saved "clearFirst" is ignored. Solo 300 does one pass: each room cleared, then its secrets, then the next.
     */
    public boolean clearsFirst() { return mode == Mode.CLEAR_THEN_SECRET; }

    public boolean isSkipUnneededSecrets() { return skipUnneededSecrets; }
    public void setSkipUnneededSecrets(boolean v) { skipUnneededSecrets = v; }
    public boolean isAutoCrypt() { return autoCrypt; }
    public void setAutoCrypt(boolean v) { autoCrypt = v; }

    public boolean isDoPuzzles() { return doPuzzles; }
    public void setDoPuzzles(boolean v) { doPuzzles = v; }

    public boolean isStatusHud() { return statusHud; }
    public void setStatusHud(boolean v) { statusHud = v; }

    public double getKeyBaseRange() { return keyBaseRange; }
    public void setKeyBaseRange(double v) {
        if (Double.isNaN(v)) {
            return;   // Math.max/min pass NaN straight through
        }
        keyBaseRange = Math.max(MIN_KEY_BASE, Math.min(MAX_KEY_BASE, v));
    }

    /** The key pickup range these settings give (DungeonKeys.pickupRange). */
    public double keyPickupRange() {
        return com.killer560.hub.doorkeys.DungeonKeys.pickupRange(keyBaseRange);
    }
}
