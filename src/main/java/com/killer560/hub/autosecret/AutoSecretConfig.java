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
    /** The old files Blood Rush is taken over from. Static paths, so a card's Reset loads without them (gui/CardReset). */
    private static final Path OLD_MAP_PATH = ModPaths.config("killer560smod-livemap.json");
    private static final Path OLD_CLEAR_PATH = ModPaths.config("killer560smod-autoclear.json");

    public static final int MIN_PUZZLE_WAIT_S = 0;
    public static final int MAX_PUZZLE_WAIT_S = 120;
    /** Hide When Low's two sliders, in percent of max health (killer560 2026-11-29: Wait Until "from 20% to 100%"). */
    public static final int MIN_HIDE_BELOW = 5, MAX_HIDE_BELOW = 90, MIN_HIDE_UNTIL = 20, MAX_HIDE_UNTIL = 100;
    public static final int MIN_SELL_SLOTS = 1, MAX_SELL_SLOTS = 5;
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
    /** Leave Rooms Early: a puzzle that only waits is left for other work until its next step; the three below say which. */
    private boolean leaveRoomsEarly = true;
    /** Tic Tac Toe: near work the tour still has goes in the computer's replies (about 3 s each on Hypixel). */
    private boolean leaveTicTacToe = false;
    /** Water Board: a near room that fits before the next lever's tick ({@link PuzzleWaits}); the run goes on until its chest opens. */
    private boolean leaveWaterBoard = false;
    /** The Quiz, with Quiz First: Ice Fill and rooms go between two questions. */
    private boolean leaveQuiz = true;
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

    private Mode mode = Mode.SOLO_300;
    private BloodRush bloodRush = BloodRush.NONE;
    /** The room whose door opens into the Blood room is secreted after every other room the run wants. */
    private boolean saveRoomBeforeBlood = true;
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
    /** Auto Crypt: the floor's Prince in every mode ({@link AutoCrypt}); Solo 300 may also take crypts it has seen when they are the cheapest score. */
    private boolean autoCrypt = false;
    /** Autopilot: secrets a route leaves are each gone to on their own path ({@link SecretFetch}). Off by default. */
    private boolean missedSecrets = false;
    private boolean grabBlessingChests = false;

    private int autopilotKey = KeyUtil.NONE;
    private RunMode runMode = RunMode.SOLO;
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
    /** Sell When Nearly Full (SellWhenFull): at this many free slots or fewer it sells the sell list in /trades. Off by default. */
    private boolean sellWhenFull = false;
    /** Sell at Run Start (SellWhenFull): the sell list is sold in the green room of each dungeon. Off by default. */
    private boolean sellAtRunStart = false;
    private int sellFreeSlots = 2;
    /** Treat puzzles like rooms (only those whose Auto Puzzles auto is on). */
    private boolean doPuzzles = true;
    /** Secret Then Clear only: puzzles go with the secrets, before the clears. Off by default. */
    private boolean puzzlesWithSecrets = false;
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
            // The two rows of older files: leavePuzzleWaits covered Water Board and Tic Tac Toe, ticTacToeGaps the second alone.
            boolean waits = ConfigJson.getBool(o, "leavePuzzleWaits", false);
            cfg.leaveRoomsEarly = ConfigJson.getBool(o, "leaveRoomsEarly", cfg.leaveRoomsEarly);
            cfg.leaveTicTacToe = ConfigJson.getBool(o, "leaveTicTacToe", waits || ConfigJson.getBool(o, "ticTacToeGaps", false));
            cfg.leaveWaterBoard = ConfigJson.getBool(o, "leaveWaterBoard", waits);
            cfg.leaveQuiz = ConfigJson.getBool(o, "leaveQuiz", cfg.leaveQuiz);
            cfg.iceFillFirst = ConfigJson.getBool(o, "iceFillFirst", cfg.iceFillFirst);
            cfg.quizFirst = ConfigJson.getBool(o, "quizFirst", cfg.quizFirst);
            cfg.autoClearRooms = ConfigJson.getBool(o, "autoClearRooms", cfg.autoClearRooms);
            cfg.setPuzzleWaitSeconds(ConfigJson.getInt(o, "puzzleWaitSeconds", cfg.puzzleWaitSeconds));
            cfg.setRouteStallSeconds(ConfigJson.getInt(o, "routeStallSeconds", cfg.routeStallSeconds));
            cfg.chatFeedback = ConfigJson.getBool(o, "chatFeedback", cfg.chatFeedback);
            cfg.autopilotKey = KeyUtil.sanitizeBind(ConfigJson.getInt(o, "autopilotKey", cfg.autopilotKey));
            cfg.sellWhenFull = ConfigJson.getBool(o, "sellWhenFull", cfg.sellWhenFull);
            cfg.sellAtRunStart = ConfigJson.getBool(o, "sellAtRunStart", cfg.sellAtRunStart);
            cfg.setSellFreeSlots(ConfigJson.getInt(o, "sellFreeSlots", cfg.sellFreeSlots));
            String mode = ConfigJson.getString(o, "runMode", cfg.runMode.name());
            for (RunMode m : RunMode.values()) {
                if (m.name().equals(mode)) {
                    cfg.runMode = m;
                }
            }
            cfg.faceDoorOnArrival = ConfigJson.getBool(o, "faceDoorOnArrival", cfg.faceDoorOnArrival);
            cfg.greenRoomWarp = ConfigJson.getBool(o, "greenRoomWarp", cfg.greenRoomWarp);
            cfg.autoEnable = ConfigJson.getBool(o, "autoEnable", cfg.autoEnable);
            cfg.hideWhenLow = ConfigJson.getBool(o, "hideWhenLow", cfg.hideWhenLow);
            cfg.setHideBelowPercent(ConfigJson.getInt(o, "hideBelow", cfg.hideBelow));
            cfg.setHideUntilPercent(ConfigJson.getInt(o, "hideUntil", cfg.hideUntil));
            String rp = ConfigJson.getString(o, "roomPlan", cfg.roomPlan.name());
            for (RoomPlan m : RoomPlan.values()) {
                if (m.name().equals(rp)) {
                    cfg.roomPlan = m;
                }
            }
            cfg.skipUnneededSecrets = ConfigJson.getBool(o, "skipUnneededSecrets", cfg.skipUnneededSecrets);
            cfg.autoCrypt = ConfigJson.getBool(o, "autoCrypt", cfg.autoCrypt);
            cfg.missedSecrets = ConfigJson.getBool(o, "missedSecrets", cfg.missedSecrets);
            cfg.grabBlessingChests = ConfigJson.getBool(o, "grabBlessingChests", cfg.grabBlessingChests);
            cfg.doPuzzles = ConfigJson.getBool(o, "doPuzzles", cfg.doPuzzles);
            cfg.puzzlesWithSecrets = ConfigJson.getBool(o, "puzzlesWithSecrets", cfg.puzzlesWithSecrets);
            // Legacy key "autopilotHud".
            cfg.statusHud = ConfigJson.getBool(o, "statusHud", ConfigJson.getBool(o, "autopilotHud", cfg.statusHud));
            cfg.saveRoomBeforeBlood = ConfigJson.getBool(o, "saveRoomBeforeBlood", cfg.saveRoomBeforeBlood);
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
        JsonObject map = ConfigJson.read(OLD_MAP_PATH);
        JsonObject clear = ConfigJson.read(OLD_CLEAR_PATH);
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
        o.addProperty("leaveRoomsEarly", leaveRoomsEarly);
        o.addProperty("leaveTicTacToe", leaveTicTacToe);
        o.addProperty("leaveWaterBoard", leaveWaterBoard);
        o.addProperty("leaveQuiz", leaveQuiz);
        o.addProperty("iceFillFirst", iceFillFirst);
        o.addProperty("quizFirst", quizFirst);
        o.addProperty("autoClearRooms", autoClearRooms);
        o.addProperty("puzzleWaitSeconds", puzzleWaitSeconds);
        o.addProperty("routeStallSeconds", routeStallSeconds);
        o.addProperty("chatFeedback", chatFeedback);
        o.addProperty("autopilotKey", autopilotKey);
        o.addProperty("runMode", getRunMode().name());
        o.addProperty("faceDoorOnArrival", faceDoorOnArrival);
        o.addProperty("greenRoomWarp", greenRoomWarp);
        o.addProperty("autoEnable", autoEnable);
        o.addProperty("hideWhenLow", hideWhenLow);
        o.addProperty("hideBelow", hideBelow);
        o.addProperty("hideUntil", hideUntil);
        o.addProperty("sellWhenFull", sellWhenFull);
        o.addProperty("sellAtRunStart", sellAtRunStart);
        o.addProperty("sellFreeSlots", sellFreeSlots);
        o.addProperty("roomPlan", getRoomPlan().name());
        o.addProperty("skipUnneededSecrets", skipUnneededSecrets);
        o.addProperty("autoCrypt", autoCrypt);
        o.addProperty("missedSecrets", missedSecrets);
        o.addProperty("grabBlessingChests", grabBlessingChests);
        o.addProperty("doPuzzles", doPuzzles);
        o.addProperty("puzzlesWithSecrets", puzzlesWithSecrets);
        o.addProperty("statusHud", statusHud);
        o.addProperty("mode", mode.name());
        o.addProperty("bloodRush", bloodRush.name());
        o.addProperty("saveRoomBeforeBlood", saveRoomBeforeBlood);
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
    public boolean isLeaveRoomsEarly() { return leaveRoomsEarly; }
    public void setLeaveRoomsEarly(boolean v) { leaveRoomsEarly = v; }
    public boolean isLeaveTicTacToe() { return leaveTicTacToe; }
    public void setLeaveTicTacToe(boolean v) { leaveTicTacToe = v; }
    public boolean isLeaveWaterBoard() { return leaveWaterBoard; }
    public void setLeaveWaterBoard(boolean v) { leaveWaterBoard = v; }
    public boolean isLeaveQuiz() { return leaveQuiz; }
    public void setLeaveQuiz(boolean v) { leaveQuiz = v; }
    public boolean leavesTicTacToe() { return leaveRoomsEarly && leaveTicTacToe; }
    public boolean leavesWaterBoard() { return leaveRoomsEarly && leaveWaterBoard; }
    public boolean leavesQuiz() { return leaveRoomsEarly && leaveQuiz; }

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
    public boolean isSellWhenFull() { return sellWhenFull; }
    public void setSellWhenFull(boolean v) { sellWhenFull = v; }
    public boolean isSellAtRunStart() { return sellAtRunStart; }
    public void setSellAtRunStart(boolean v) { sellAtRunStart = v; }
    public int getSellFreeSlots() { return sellFreeSlots; }
    public void setSellFreeSlots(int v) { sellFreeSlots = Math.max(MIN_SELL_SLOTS, Math.min(MAX_SELL_SLOTS, v)); }

    /** Derived from {@link #getMode()}: Secrets Then Clears for Secret Then Clear. */
    public RoomPlan getRoomPlan() { return mode == Mode.SECRET_THEN_CLEAR ? RoomPlan.SECRETS_THEN_CLEARS : RoomPlan.FASTEST_TOTAL; }
    public void setRoomPlan(RoomPlan v) { roomPlan = v == null ? RoomPlan.FASTEST_TOTAL : v; }

    public Mode getMode() { return mode; }
    public void setMode(Mode v) { mode = v == null ? Mode.SOLO_300 : v; }
    public BloodRush getBloodRush() { return bloodRush; }
    public void setBloodRush(BloodRush v) { bloodRush = v == null ? BloodRush.NONE : v; }
    public boolean isSaveRoomBeforeBlood() { return saveRoomBeforeBlood; }
    public void setSaveRoomBeforeBlood(boolean v) { saveRoomBeforeBlood = v; }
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
    public boolean isMissedSecrets() { return missedSecrets; }
    public void setMissedSecrets(boolean v) { missedSecrets = v; }
    public boolean isGrabBlessingChests() { return grabBlessingChests; }
    public void setGrabBlessingChests(boolean v) { grabBlessingChests = v; }
    public void setAutoCrypt(boolean v) { autoCrypt = v; }

    public boolean isDoPuzzles() { return doPuzzles; }
    public void setDoPuzzles(boolean v) { doPuzzles = v; }

    public boolean isPuzzlesWithSecrets() { return puzzlesWithSecrets; }
    public void setPuzzlesWithSecrets(boolean v) { puzzlesWithSecrets = v; }
    /** The switch counts only under Do Puzzles in Secret Then Clear. */
    public boolean puzzlesGoWithSecrets() { return puzzlesWithSecrets && doPuzzles && mode == Mode.SECRET_THEN_CLEAR; }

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
