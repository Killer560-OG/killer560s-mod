package com.killer560.hub.splittimers;

import com.killer560.hub.bloodcamp.BloodCampConfig;
import com.killer560.hub.bloodcamp.BloodCampStats;
import com.killer560.hub.secrets.DungeonState;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

/**
 * Predict End Camp Time: when "You have proven yourself" will come, re-estimated on every kill and every half second.
 * <p>
 * The Watcher sends his mobs on his own schedule, so the end starts as speak line + the floor's usual kill phase, and is
 * handed over to "last kill + time per mob left" as the count falls. Constants are fitted on recorded camps.
 */
public final class WatcherEndPredictor {

    /** Door to "Let's see how you can handle this.". */
    private static final long SPEAK_PRIOR_MS = 15_400L;
    /** His long intro (the knocked-down pillars) puts the speak line this much later. */
    private static final long LONG_INTRO_MS = 8_000L;
    private static final String LONG_INTRO =
            "[BOSS] The Watcher: I've knocked down those pillars to go for a more...open concept.";
    /** After a kill: this long plus {@link #PER_MOB_MS} for each mob left; trusted fully at 0 left, not at all at {@link #FULL}. */
    private static final long AFTER_KILL_MS = 1_000L, PER_MOB_MS = 2_200L;
    private static final double FULL = 20.0;

    private static long doorMs, speakMs, lastKillMs, endMs;
    private static int left = -1;
    private static String floor = "";
    private static boolean done, longIntro;
    private static long tickCount;
    /** The HUD text, rebuilt only when the displayed second changes. */
    private static String text = "";
    private static long textKey = Long.MIN_VALUE;

    private WatcherEndPredictor() {
    }

    /** False in a jar without Blood Camp, which holds the switch. */
    private static boolean predictOn() {
        return com.killer560.hub.modules.Modules.installed("bloodcamp") && BloodCampConfig.getInstance().isPredictEndOn();
    }

    static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(com.killer560.hub.util.FeatureGuard.end("WatcherEndPredictor.sample", client -> {
            if (doorMs != 0L && !done && ++tickCount % 10 == 0 && predictOn()) {
                sample(BloodCampStats.mobsLeftNow(), System.currentTimeMillis());
            }
        }));
    }

    /** Speak line to camp end: measured on F7 and M7, elsewhere seconds per mob times the camp's 8 + tier mobs. */
    static long killPhaseMs(String floor) {
        if ("F7".equals(floor)) {
            return 35_900L;
        }
        if ("M7".equals(floor)) {
            return 40_500L;
        }
        int tier = floor.isEmpty() ? 0 : Math.max(0, Character.digit(floor.charAt(floor.length() - 1), 10));
        return (floor.endsWith("3") ? 3_260L : 2_300L) * (8 + tier);
    }

    static synchronized void reset() {
        doorMs = speakMs = lastKillMs = endMs = 0L;
        left = -1;
        done = longIntro = false;
        textKey = Long.MIN_VALUE;
    }

    /** One chat line (stripped) at {@code now}; runs whether or not Watcher Helper is on. */
    static synchronized void onLine(String plain, long now) {
        if (!predictOn() || !DungeonState.isInDungeon()) {
            return;
        }
        if ("Starting in 1 second.".equals(plain)) {
            reset();
        } else if (SplitTimersFeature.BLOOD_OPENED.pattern().matcher(plain).matches()) {
            if (doorMs == 0L) {
                onDoor(now, DungeonState.getFloor());
            }
        } else if (SplitTimersFeature.WATCHER_FIGHT.matcher(plain).matches()) {
            if (doorMs != 0L && speakMs == 0L) {
                onSpeak(now);
            }
        } else if (SplitTimersFeature.WATCHER_DONE.pattern().matcher(plain).matches()) {
            onDone();
        } else if (LONG_INTRO.equals(plain)) {
            longIntro = true;
        }
    }

    static synchronized void onDoor(long now, String floorName) {
        reset();
        doorMs = now;
        floor = floorName == null ? "" : floorName;
        sample(-1, now);
    }

    static synchronized void onSpeak(long now) {
        speakMs = now;
        sample(left, now);
    }

    static synchronized void onDone() {
        done = true;
    }

    /** A bar reading ({@code mobsLeft} -1 = no bar, keep the last) at {@code now}: recomputes the estimate. */
    static synchronized void sample(int mobsLeft, long now) {
        if (doorMs == 0L || done) {
            return;
        }
        if (mobsLeft >= 0 && mobsLeft != left) {
            if (left >= 0 && mobsLeft < left && speakMs != 0L) {
                lastKillMs = now;
            }
            left = mobsLeft;
        }
        long kill = killPhaseMs(floor);
        if (speakMs == 0L) {
            endMs = Math.max(doorMs + SPEAK_PRIOR_MS + (longIntro ? LONG_INTRO_MS : 0L), now + 1_000L) + kill;
            return;
        }
        long end = speakMs + kill;
        if (lastKillMs != 0L) {
            double w = Math.max(0.0, 1.0 - left / FULL);
            end = Math.round((1 - w) * end + w * (lastKillMs + AFTER_KILL_MS + PER_MOB_MS * left));
        }
        endMs = Math.max(end, now + 1_000L + 500L * Math.max(0, left));
    }

    static synchronized long endMsForTest() {
        return endMs;
    }

    /** "Camp Ends: ~23s" at {@code now}, or "" when there is no camp to predict. */
    public static synchronized String text(long now) {
        if (doorMs == 0L || done || endMs == 0L) {
            return "";
        }
        long sec = Math.max(0L, (endMs - now + 500L) / 1000L);
        long key = left == 0 ? -1L : sec;
        if (key != textKey) {
            textKey = key;
            text = left == 0 ? "Camp Ends: any second" : "Camp Ends: ~" + sec + "s";
        }
        return text;
    }
}
