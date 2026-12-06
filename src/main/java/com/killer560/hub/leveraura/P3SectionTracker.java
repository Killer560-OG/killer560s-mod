package com.killer560.hub.leveraura;

import com.killer560.hub.fastleap.Floor7Tracker;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.secrets.DungeonRun;
import com.killer560.hub.util.ChatObserver;
import net.minecraft.client.Minecraft;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * F7/M7 P3 section progress read from chat, shared by In Boss ({@link LeverAuraFeature}) and the Lights Device so the two
 * never disagree about whether S2 is open. A section advances on "(n/n)" plus "The gate has been destroyed!", or on a
 * different count after it was complete; "The Core entrance is opening!" is section 5. Tracked whatever feature is on.
 */
public final class P3SectionTracker {

    // Same completion regex as Floor7Tracker. The name group must be a real username: ".{1,16}" also matched
    // "[VIP] Bob: a", so chat could forge a stage completion.
    private static final Pattern TERM_COMPLETED =
            Pattern.compile("^([A-Za-z0-9_]{1,16}) (activated|completed) a (terminal|lever|device)! \\((\\d)/(\\d)\\)(?:\\s.*)?$");
    private static final String GOLDOR_START = "[BOSS] Goldor: Who dares trespass into my domain?";
    private static final String GATE_DESTROYED = "The gate has been destroyed!";
    private static final String CORE_OPENING = "The Core entrance is opening!";

    private static int section = 1;
    private static int sectionCurrent = 0;
    private static int sectionTotal = 0;
    private static boolean sectionGate = false;
    private static boolean lightsCompleted = false;
    private static boolean ssCompleted = false;
    /** Whether Goldor's opening line was seen this run - p3sim.net can skip it (see {@link #onChat}). */
    private static boolean sawGoldorStart = false;
    private static int generation = 0;
    private static final DungeonRun.Tracker RUN = new DungeonRun.Tracker();
    private static boolean registered = false;

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-leveraura");

    /** One P3 objective line, attributed to the section it was done in (before any advance it causes). */
    public interface ObjectiveListener {
        void onObjective(int section, String name, String kind, int current, int total);
    }

    private static final java.util.List<ObjectiveListener> LISTENERS = new java.util.concurrent.CopyOnWriteArrayList<>();

    private P3SectionTracker() {
    }

    /** P3 Status: told of every objective line with the section it belongs to. */
    public static void addObjectiveListener(ObjectiveListener l) {
        LISTENERS.add(l);
    }

    /** True while P3 is running: Goldor's line (or a first objective line) seen this world, core not yet opening. */
    public static boolean running() {
        return (sawGoldorStart || sectionTotal > 0 || section > 1) && section <= 4;
    }

    /** The current section's objectives done and in total, from its last "(n/m)" line (0/0 before the first). */
    public static int sectionCurrent() {
        return sectionCurrent;
    }

    public static int sectionTotal() {
        return sectionTotal;
    }

    /**
     * AP3's {@code sectiondone}: true once section {@code s} (1..4) has all objectives done or the tracker moved past it.
     * {@link #setSection} clears the count, so a section with no line of its own yet reads 0/0, not done.
     */
    public static boolean sectionDone(int s) {
        return section > s || (section == s && sectionTotal > 0 && sectionCurrent >= sectionTotal);
    }

    /** True while P3 has started and section 1 is the active section (not finished). I3 Leap's window (with standing in S3). */
    public static boolean s1Active() {
        return running() && section == 1 && !sectionDone(1);
    }

    /** True while P3 has started and section 1 or 2 is the active, unfinished section. I4 Leap's window (with standing at SS). */
    public static boolean s1OrS2Active() {
        return running() && (section == 1 || section == 2) && !sectionDone(section);
    }

    /** Whether "The gate has been destroyed!" was seen in the current section. */
    public static boolean gateDestroyed() {
        return sectionGate;
    }

    /** Subscribes to chat once (both features call it; only the first does anything). */
    public static void register() {
        if (registered) {
            return;
        }
        registered = true;
        ChatObserver.subscribe(message -> onChat(ChatObserver.strip(message)));
    }

    /** Called at the top of each user's tick: a new world is a new run. Idempotent within a tick. */
    public static void poll(Minecraft client) {
        if (RUN.newRun(client.level)) {
            resetRun();
        }
    }

    /** 1..4 for P3's sections, 5 once the core is opening. */
    public static int section() {
        return section;
    }

    /** True once the S2 Lights device was completed this run (by anyone). */
    public static boolean lightsCompleted() {
        return lightsCompleted;
    }

    /** True once the S1 device, Simon Says, was completed this run (by anyone). AP3's {@code ss} modifier. */
    public static boolean ssCompleted() {
        return ssCompleted;
    }

    /** Bumped on every run reset (Goldor's line, a world change). */
    public static int generation() {
        return generation;
    }

    static void onChat(String plain) {
        if (plain == null || !DungeonState.isF7OrM7()) {
            return;
        }
        plain = plain.trim();
        if (GOLDOR_START.equals(plain)) {
            LOGGER.info("[LeverAura] P3 sections: Goldor's opening line - new run");
            resetRun();
            sawGoldorStart = true;
            // The mod's boss sim can start a fight at any section with the player standing in it (as Floor7Tracker does).
            Floor7Tracker.Stage at = DungeonState.isSimBoss() ? Floor7Tracker.getStageAt() : Floor7Tracker.Stage.UNKNOWN;
            if (at.number >= 2 && at.number <= 4) {
                setSection(at.number);
            }
            return;
        }
        if (CORE_OPENING.equals(plain)) {
            LOGGER.info("[LeverAura] P3 sections: core entrance opening (from section {})", section);
            setSection(5);
            return;
        }
        if (GATE_DESTROYED.equals(plain)) {
            LOGGER.info("[LeverAura] P3 sections: gate destroyed in section {} ({}/{})", section, sectionCurrent, sectionTotal);
            sectionGate = true;
            checkSectionAdvance();
            return;
        }
        Matcher m = TERM_COMPLETED.matcher(plain);
        if (!m.matches()) {
            return;
        }
        int cur = parse(m.group(4));
        int tot = parse(m.group(5));
        // No start line (p3sim.net, mid-run join): take the section from where the player stands, as Floor7Tracker does.
        if (!sawGoldorStart && section == 1 && sectionTotal == 0) {
            Floor7Tracker.Stage at = Floor7Tracker.getStageAt();
            if (at.number >= 2 && at.number <= 4) {
                LOGGER.info("[LeverAura] P3 sections: no Goldor line seen, section taken from position: S{}", at.number);
                setSection(at.number);
            }
        }
        // Missed gate line fallback: this section was already complete and a line from a different count arrives.
        if (sectionTotal > 0 && sectionCurrent == sectionTotal && (tot != sectionTotal || cur < sectionCurrent)) {
            LOGGER.info("[LeverAura] P3 sections: missed gate line - section {} was {}/{}, new line {}/{}", section,
                    sectionCurrent, sectionTotal, cur, tot);
            setSection(section + 1);
        }
        int ls = lineSection(m.group(1), tot);
        if (ls == section) {
            sectionCurrent = cur;
            sectionTotal = tot;
        }
        LOGGER.info("[LeverAura] P3 sections: {} {} ({}/{}) in section {}", m.group(2), m.group(3), cur, tot, ls);
        if (ls == 2 && "device".equals(m.group(3)) && !lightsCompleted) {
            // S2 has exactly one device - the Lights device.
            lightsCompleted = true;
            LOGGER.info("[LeverAura] P3 sections: Lights device completed");
        }
        if (ls == 1 && "device".equals(m.group(3)) && !ssCompleted) {
            // S1 has exactly one device - Simon Says (AP3's "ss" modifier).
            ssCompleted = true;
            LOGGER.info("[LeverAura] P3 sections: Simon Says device completed");
        }
        for (ObjectiveListener l : LISTENERS) {
            try {
                l.onObjective(ls, m.group(1), m.group(3), cur, tot);
            } catch (RuntimeException e) {
                LOGGER.error("[LeverAura] P3 objective listener threw", e);
            }
        }
        checkSectionAdvance();
    }

    /**
     * The section an objective line belongs to. A section can be worked ahead of the gate, and S2's total is 8, the others 7:
     * an 8 is S2, a 7 while still in S1 or S2 is the S3/S4 the player stands in, and in S1 a teammate's 7 is S1's.
     */
    private static int lineSection(String name, int tot) {
        if (tot == 8 && section <= 2) {
            return 2;
        }
        if (tot == 7 && (section == 2 || section == 1 && isSelf(name))) {
            int at = Floor7Tracker.getStageAt().number;
            return at >= 3 && at <= 4 ? at : section;
        }
        return section;
    }

    private static boolean isSelf(String name) {
        Minecraft client = Minecraft.getInstance();
        return client.player != null && client.player.getGameProfile().name().equalsIgnoreCase(name);
    }

    private static void checkSectionAdvance() {
        if (section <= 3 && sectionGate && sectionTotal > 0 && sectionCurrent == sectionTotal) {
            setSection(section + 1);
        }
    }

    private static void setSection(int s) {
        if (s == section) {
            return;
        }
        LOGGER.info("[LeverAura] P3 sections: section {} -> {}", section, s);
        section = s;
        sectionCurrent = 0;
        sectionTotal = 0;
        sectionGate = false;
    }

    private static void resetRun() {
        if (section != 1 || sectionTotal != 0 || lightsCompleted || ssCompleted) {
            LOGGER.info("[LeverAura] P3 sections: run reset (was section {} {}/{} lights={} ss={}), generation {}",
                    section, sectionCurrent, sectionTotal, lightsCompleted, ssCompleted, generation + 1);
        }
        section = 1;
        sectionCurrent = 0;
        sectionTotal = 0;
        sectionGate = false;
        sawGoldorStart = false;
        lightsCompleted = false;
        ssCompleted = false;
        generation++;
    }

    private static int parse(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
