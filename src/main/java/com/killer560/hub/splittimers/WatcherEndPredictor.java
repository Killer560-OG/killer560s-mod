package com.killer560.hub.splittimers;

import com.killer560.hub.bloodcamp.BloodCampConfig;
import com.killer560.hub.bloodcamp.BloodCampStats;
import com.killer560.hub.secrets.DungeonState;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

/**
 * Predict End Camp Time: when "You have proven yourself" will come, re-estimated on every kill and every half second.
 * <p>
 * End = last reference (speak line or last kill) + mobs left x seconds per mob. Seconds per mob start at the floor's prior
 * (the median of the real Watchers: speak to done over the camp size) and blend with this run's own pace, the prior
 * weighing {@link #K0} kills.
 */
public final class WatcherEndPredictor {

    /** Door to "Let's see how you can handle this.", median of 648 real Watchers (11-22 s). */
    static final long SPEAK_PRIOR_MS = 15_650L;
    /** Pseudo-kills the prior weighs against this run's observed pace. */
    private static final double K0 = 3.0;

    private static long doorMs, speakMs, lastKillMs, endMs;
    private static int size, left = -1;
    private static String floor = "";
    private static boolean done;
    private static long tickCount;
    /** The HUD text, rebuilt only when the displayed second changes. */
    private static String text = "";
    private static long textKey = Long.MIN_VALUE;

    private WatcherEndPredictor() {
    }

    static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (doorMs != 0L && !done && ++tickCount % 10 == 0 && BloodCampConfig.getInstance().isPredictEndOn()) {
                sample(BloodCampStats.mobsLeftNow(), BloodCampStats.campSize(), System.currentTimeMillis());
            }
        });
    }

    /** Seconds per mob before this run says anything: the median of speak to done over the camp size. */
    static long priorPerMobMs(String floor) {
        return floor != null && floor.endsWith("3") ? 3_260L : 2_300L;
    }

    static synchronized void reset() {
        doorMs = speakMs = lastKillMs = endMs = 0L;
        left = -1;
        size = 0;
        done = false;
        textKey = Long.MIN_VALUE;
    }

    /** One chat line (stripped) at {@code now}; runs whether or not Watcher Helper is on. */
    static synchronized void onLine(String plain, long now) {
        if (!BloodCampConfig.getInstance().isPredictEndOn() || !DungeonState.isInDungeon()) {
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
        }
    }

    static synchronized void onDoor(long now, String floorName) {
        reset();
        doorMs = now;
        floor = floorName == null ? "" : floorName;
        sample(-1, 0, now);
    }

    static synchronized void onSpeak(long now) {
        speakMs = now;
        sample(left, size, now);
    }

    static synchronized void onDone() {
        done = true;
    }

    /** A bar reading ({@code mobsLeft} -1 = no bar yet, keep the last) at {@code now}: recomputes the estimate. */
    static synchronized void sample(int mobsLeft, int campSize, long now) {
        if (doorMs == 0L || done) {
            return;
        }
        if (campSize > 0) {
            size = campSize;
        } else if (size == 0) {
            size = 8 + (floor.isEmpty() || !Character.isDigit(floor.charAt(floor.length() - 1)) ? 0 : floor.charAt(floor.length() - 1) - '0');
        }
        if (mobsLeft >= 0 && mobsLeft != left) {
            if (left >= 0 && mobsLeft < left && speakMs != 0L) {
                lastKillMs = now;
            }
            left = mobsLeft;
        }
        int l = left < 0 ? size : left;
        int kills = Math.max(0, size - l);
        double prior = priorPerMobMs(floor);
        double rate = lastKillMs > speakMs && kills > 0 ? (prior * K0 + (lastKillMs - speakMs)) / (K0 + kills) : prior;
        long ref = speakMs == 0L ? Math.max(doorMs + SPEAK_PRIOR_MS, now) : Math.max(speakMs, lastKillMs);
        long end = ref + Math.round(l * rate);
        if (end < now) {
            end = now + Math.round(Math.min(rate, 2_000.0));
        }
        endMs = end;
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
