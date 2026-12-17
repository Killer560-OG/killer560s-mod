package com.killer560.hub.fastleap;

import com.killer560.hub.secrets.DungeonState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.world.entity.player.Player;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * F7/M7 boss phase + P3 stage tracking: chat-driven phase ({@link #getPhase}), position-driven phase/stage ({@link #getPhaseAt}, {@link #getStageAt}), and the StageComplete / StageComplete.Full events delivered to a {@link Listener}.
 */
public final class Floor7Tracker {

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-fastleap");

    public enum Phase {
        UNKNOWN, P1, P2, P3, P4, P5
    }

    /** The reference {@code Stage}: per-section terminal/lever/device progress, gate state, and section transitions. */
    public enum Stage {
        UNKNOWN(0), S1(1), S2(2), S3(3), S4(4), S5(5);

        // The reference REGEX_TERM_COMPLETED, plus an optional trailing suffix so a line annotated by another mod still matches.
        // The name group is a REAL username, not any 16 characters.
        //
        // ".{1,16}" would match "[VIP] Bob: a", so a player typing "a completed a terminal! (7/7)" could forge a stage completion.
        // A Minecraft name is letters, digits and underscore, which no chat prefix can be.
        public static final Pattern TERM_COMPLETED =
                Pattern.compile("^([A-Za-z0-9_]{1,16}) (activated|completed) a (terminal|lever|device)! \\((\\d)/(\\d)\\)(?:\\s.*)?$");

        public final int number;
        private int current = 0;
        private int total = 0;
        private boolean gateDestroyed = false;
        private long endTime = 0L;

        Stage(int number) {
            this.number = number;
        }

        public boolean gate() {
            return this == S4 || gateDestroyed;
        }

        public boolean objectivesCompleted() {
            return total > 0 && current == total;
        }

        Stage process(String message) {
            Matcher m = TERM_COMPLETED.matcher(message);
            if (m.matches()) {
                current = parse(m.group(4));
                total = parse(m.group(5));
                if (objectivesCompleted() && listener != null) {
                    listener.onStageComplete(this);
                }
            }
            if ("The gate has been destroyed!".equals(message)) {
                gateDestroyed = true;
            }
            if (!objectivesCompleted() || !gate() || endTime != 0L) {
                return this;
            }
            endTime = System.currentTimeMillis();
            return switch (this) {
                case S1 -> S2;
                case S2 -> S3;
                case S3 -> S4;
                default -> this; // S5 starts on core opening
            };
        }

        void reset() {
            current = 0;
            total = 0;
            gateDestroyed = false;
            endTime = 0L;
        }

        static void resetAll() {
            for (Stage s : values()) {
                s.reset();
            }
        }

        private static int parse(String s) {
            try {
                return Integer.parseInt(s);
            } catch (NumberFormatException e) {
                return 0;
            }
        }
    }

    public interface Listener {
        /** The reference {@code DungeonEvent.StageComplete}: every objective of {@code stage} is done (gate may still be up). */
        void onStageComplete(Stage stage);

        /** The reference {@code DungeonEvent.StageComplete.Full}: the tracker moved past {@code stage}. */
        void onStageCompleteFull(Stage stage);
    }

    private static Listener listener;
    private static Phase phase = Phase.UNKNOWN;
    private static Stage stage = Stage.UNKNOWN;
    private static int simRestarts;
    private static boolean stormDead;
    private static final String STORM_DEATH_LINE = "[BOSS] Storm: I should have known that I stood no chance.";
    /** The last boss heard was Maxor or Storm and nothing from P3 on since. The position fallback can say P3 during Storm. */
    private static boolean heardPreP3;

    private Floor7Tracker() {
    }

    static void setListener(Listener l) {
        listener = l;
    }

    /** The reference {@code Dungeon.getBoss} per floor, from the player's position. */
    public static boolean inBoss() {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || !DungeonState.isInDungeon()) {
            return false;
        }
        int floor = floorNumber();
        double x = client.player.getX();
        double z = client.player.getZ();
        return switch (floor) {
            case 1 -> x > -71 && z > -39;
            case 2, 3, 4 -> x > -39 && z > -39;
            case 5, 6 -> x > -39 && z > -7;
            case 7 -> x > -7 && z > -7;
            default -> false;
        };
    }

    /** @return 1-7 from DungeonState's "F7"/"M3" floor string (the sim override reports "F7"), else 0. */
    public static int floorNumber() {
        String floor = DungeonState.getFloor();
        if (floor == null || floor.length() < 2) {
            return 0;
        }
        char c = floor.charAt(floor.length() - 1);
        return Character.isDigit(c) ? c - '0' : 0;
    }

    /** The reference {@code Floor7.inF7Boss}. */
    public static boolean inF7Boss() {
        return DungeonState.isF7OrM7() && inBoss();
    }

    static void onChat(String unformatted) {
        if (!inF7Boss()) {
            return;
        }
        switch (unformatted) {
            case "[BOSS] Maxor: WELL! WELL! WELL! LOOK WHO'S HERE!" -> {
                Stage.resetAll();
                stormDead = false;
                if (isOnP3Sim()) {
                    onSimRestart("Maxor");
                } else {
                    updateState(Phase.P1, null);
                }
            }
            case "[BOSS] Storm: Pathetic Maxor, just like expected." -> {
                if (isOnP3Sim()) {
                    Stage.resetAll();
                    onSimRestart("Storm");
                } else {
                    updateState(Phase.P2, null);
                }
            }
            case STORM_DEATH_LINE -> stormDead = true;
            case "[BOSS] Goldor: Who dares trespass into my domain?" -> {
                Stage.resetAll();
                // On Hypixel P3 always opens at S1; the mod's boss sim can start a fight at any section, with the
                // player already standing in it.
                Stage at = DungeonState.isSimBoss() ? getStageAt() : Stage.UNKNOWN;
                updateState(Phase.P3, at.number >= 1 && at.number <= 5 ? at : Stage.S1);
            }
            // Not Goldor's death line, since it can be dialogue-skipped
            case "[BOSS] Necron: Finally, I heard so much about you. The Eye likes you very much.",
                 "[BOSS] Necron: You went further than any human before, congratulations." -> updateState(Phase.P4, Stage.UNKNOWN);
            case "The Core entrance is opening!" -> updateState(null, Stage.S5);
            default -> {
                if (phase != Phase.P5 && P5_START.matcher(unformatted).matches()) {
                    updateState(Phase.P5, null);
                }
            }
        }
        if (heardPreP3 && Stage.TERM_COMPLETED.matcher(unformatted).matches()) {
            heardPreP3 = false;
        }
        // Goldor's opening line can be missed (p3sim skips it; on Hypixel a dialogue-skip perk, a late join or a changed line): with the chat phase still before P3, the first terminal/lever/device line while standing in P3 starts P3 at the section you're in (these exist only in P3, so a completion line is proof).
        if (beforeP3(phase) && getPhaseAt() == Phase.P3 && Stage.TERM_COMPLETED.matcher(unformatted).matches()) {
            inferP3("a completion line");
        }
        if (phase == Phase.P3 && stage.number >= 1 && stage.number <= 4) {
            Stage next = stage.process(unformatted);
            if (next != stage) {
                updateState(null, next);
            }
        }
    }

    /**
     * The start of Phase 5: Necron's death line, or the Wither King's first line ("Ohh?" / "You... again?"); since SkyBlock 0.27.2 sped boss dialogue up, Necron's line is no longer trusted for M7 P5. Either line counts, whichever arrives first. Anchored and bounded: a player's chat line cannot start with "[BOSS]".
     */
    public static final Pattern P5_START = Pattern.compile(
            "^(?:\\[BOSS\\] Necron: All this, for nothing\\.\\.\\.|\\[BOSS\\] (?:The )?Wither King: .{1,160})$");

    private static boolean beforeP3(Phase p) {
        return p == Phase.UNKNOWN || p == Phase.P1 || p == Phase.P2;
    }

    private static void inferP3(String why) {
        Stage at = getStageAt();
        Stage.resetAll();
        phase = Phase.P3;
        stage = at.number >= 1 && at.number <= 4 ? at : Stage.S1;
        LOGGER.info("[FastLeap] No Goldor line seen - inferred P3 {} from {}", stage, why);
    }

    /** Ticks in a row the player has stood in the P3 band while Goldor's line was due. */
    private static int p3BandTicks;
    /** One second in the band: P3's floor lies between P2 and P4, so a full second there is being in P3. */
    private static final int P3_BAND_TICKS = 20;
    /** After Storm's death line Goldor's follows in about 60 ticks, so the fallback waits well past that. */
    private static final int AFTER_STORM_TICKS = 100;

    /**
     * Position fallback for a missed Goldor line (not in a sim fight, whose own lines are the phase). Height alone proves nothing while Storm lives: pre-device players stand in P3 for his whole fight, so after a heard Storm it needs his death line first. With no boss line heard at all (a rejoin), standing in P3 is enough.
     */
    static void tick() {
        if (!(phase == Phase.UNKNOWN || phase == Phase.P2 && stormDead)
                || DungeonState.isSimBoss() || !inF7Boss() || getPhaseAt() != Phase.P3) {
            p3BandTicks = 0;
            return;
        }
        int need = phase == Phase.P2 ? AFTER_STORM_TICKS : P3_BAND_TICKS;
        if (++p3BandTicks >= need) {
            p3BandTicks = 0;
            inferP3("standing in P3 for " + need + " ticks");
        }
    }

    /**
     * p3sim.net prints Maxor's opening line on every spawn and restart even though the sim IS Phase 3, and most sim modes never print Goldor's line; treating it as P1 would leave the chat phase at P1 for the whole session and every feature gated on P3 inert. Only reached when the server address contains "p3sim"; Hypixel's handling is untouched.
     */
    private static void onSimRestart(String who) {
        simRestarts++;
        if (getPhaseAt() == Phase.P3) {
            // Sim spawn (100.5, 117, 40.5) is S1; a restart mid-section lands you back there too. Same S1 fallback and
            // 1..4 cap as the completion-line inference below.
            Stage at = getStageAt();
            phase = Phase.P3;
            stage = at.number >= 1 && at.number <= 4 ? at : Stage.S1;
        } else {
            // Line arrived before the teleport put us in the P3 band - stay undecided so the position fallbacks (here
            // and in Ap3Feature.currentPhase) can still take over, instead of pinning P1.
            phase = Phase.UNKNOWN;
            stage = Stage.UNKNOWN;
        }
        LOGGER.info("[FastLeap] p3sim {} line = sim (re)start -> phase={} stage={}", who, phase, stage);
    }

    /** How many p3sim (re)starts have been heard since the mod loaded, so a feature (a running AP3 chain must stop on a restart) can notice one without a listener. */
    public static int simRestartCount() {
        return simRestarts;
    }

    /** True while connected to p3sim.net (server address contains "p3sim"); same test SkyblockGate uses privately. */
    public static boolean isOnP3Sim() {
        ServerData server = Minecraft.getInstance().getCurrentServer();
        return server != null && server.ip != null && server.ip.toLowerCase(Locale.ROOT).contains("p3sim");
    }

    /** True while chat says Maxor or Storm is still the fight: no P3 device is live yet. */
    public static boolean beforeGoldor() {
        return heardPreP3 && inF7Boss();
    }

    static void onWorldChange() {
        heardPreP3 = false;
        p3BandTicks = 0;
        stormDead = false;
        Stage.resetAll();
        phase = Phase.UNKNOWN;
        stage = Stage.UNKNOWN;
    }

    private static void updateState(Phase newPhase, Stage newStage) {
        Stage oldStage = stage;
        if (newPhase != null) {
            phase = newPhase;
            heardPreP3 = newPhase == Phase.P1 || newPhase == Phase.P2;
        }
        if (newStage != null) {
            stage = newStage;
        }
        // Explicitly setting the same stage still completes it
        if (newStage != null && oldStage != Stage.UNKNOWN && listener != null) {
            listener.onStageCompleteFull(oldStage);
        }
    }

    public static Phase getPhase() {
        return inF7Boss() ? phase : Phase.UNKNOWN;
    }

    public static Phase getPhaseAt() {
        Player player = Minecraft.getInstance().player;
        if (player == null || !inF7Boss()) {
            return Phase.UNKNOWN;
        }
        return phaseAtY(player.getY());
    }

    /** The phase whose arena a height belongs to (a player's, or a boss wither's). */
    public static Phase phaseAtY(double y) {
        if (y > 210) {
            return Phase.P1;
        }
        if (y > 155) {
            return Phase.P2;
        }
        if (y > 100) {
            return Phase.P3;
        }
        return y > 45 ? Phase.P4 : Phase.P5;
    }

    public static Stage getStage() {
        return inF7Boss() ? stage : Stage.UNKNOWN;
    }

    public static Stage getStageAt() {
        Player player = Minecraft.getInstance().player;
        if (player == null || getPhaseAt() != Phase.P3) {
            return Stage.UNKNOWN;
        }
        double x = player.getX();
        double z = player.getZ();
        if (in(x, 89, 113) && in(z, 30, 122)) {
            return Stage.S1;
        }
        if (in(x, 19, 111) && in(z, 121, 145)) {
            return Stage.S2;
        }
        if (in(x, -6, 19) && in(z, 51, 143)) {
            return Stage.S3;
        }
        if (in(x, -2, 90) && in(z, 27, 51)) {
            return Stage.S4;
        }
        return in(x, 41, 68) && in(z, 59, 117) ? Stage.S5 : Stage.UNKNOWN;
    }

    public static boolean inPhase(Phase... phases) {
        Phase p = getPhase();
        for (Phase candidate : phases) {
            if (candidate == p) {
                return true;
            }
        }
        return false;
    }

    public static boolean inPhaseAt(Phase target) {
        return getPhaseAt() == target;
    }

    private static boolean in(double v, double min, double max) {
        return v >= min && v <= max;
    }

    /**
     * The boss phase you are in: chat-driven first; when no boss dialogue has been heard yet this world (a mid-run
     * rejoin; p3sim before its Maxor line) the position-based phase is used. UNKNOWN outside the F7/M7 boss.
     */
    public static Phase currentPhase() {
        if (!inF7Boss()) {
            return Phase.UNKNOWN;
        }
        Phase chat = getPhase();
        return chat != Phase.UNKNOWN ? chat : getPhaseAt();
    }

    /** The P3 section you are standing in (1-5), position first, else the chat-tracked stage; 0 when unknown or not P3. */
    public static int currentSectionNumber() {
        if (currentPhase() != Phase.P3) {
            return 0;
        }
        Stage at = getStageAt();
        if (at == Stage.UNKNOWN) {
            at = getStage();
        }
        return at.number;
    }
}
