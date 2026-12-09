package com.killer560.hub.splittimers;

import com.killer560.hub.bloodcamp.BloodCampStats;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.hud.HudElement;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.hud.HudVisibility;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.Locale;

/**
 * Predict End Camp Time: when "You have proven yourself" will come, re-estimated on every kill and every half second.
 * <p>
 * End = last reference (speak line or last kill) + mobs left x seconds per mob. Seconds per mob start at the floor's prior
 * (the median of the real Watchers: speak to done over the camp size) and blend with this run's own pace, the prior
 * weighing {@link #K0} kills. The band is relative to the time left and narrows as kills arrive, so the estimate starts
 * rough and tightens.
 */
final class WatcherEndPredictor {

    /** Door to "Let's see how you can handle this.", median of 648 real Watchers (11-22 s). */
    static final long SPEAK_PRIOR_MS = 15_650L;
    /** Pseudo-kills the prior weighs against this run's observed pace. */
    private static final double K0 = 3.0;

    private static long doorMs, speakMs, lastKillMs, endMs, lowMs, highMs;
    private static int size, left = -1;
    private static String floor = "";
    private static boolean done;
    private static long tickCount;
    /** The HUD text, rebuilt only when the displayed second or band changes. */
    private static String text = "";
    private static long textKey = Long.MIN_VALUE;

    private WatcherEndPredictor() {
    }

    static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (doorMs != 0L && !done && ++tickCount % 10 == 0 && WatcherHelperConfig.getInstance().isPredictEnd()) {
                sample(BloodCampStats.mobsLeftNow(), BloodCampStats.campSize(), System.currentTimeMillis());
            }
        });
        com.killer560.hub.hud.HudElementRegistry.register(HUD);
    }

    /** Seconds per mob before this run says anything: the median of speak to done over the camp size. */
    static long priorPerMobMs(String floor) {
        return floor != null && floor.endsWith("3") ? 3_260L : 2_300L;
    }

    static synchronized void reset() {
        doorMs = speakMs = lastKillMs = endMs = lowMs = highMs = 0L;
        left = -1;
        size = 0;
        done = false;
        textKey = Long.MIN_VALUE;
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
        double rel = (speakMs == 0L ? 0.35 : 0.12) + 0.4 / (1 + kills);
        endMs = end;
        lowMs = now + Math.round((end - now) * (1 - rel));
        highMs = now + Math.round((end - now) * (1 + rel));
    }

    static synchronized long endMsForTest() {
        return endMs;
    }

    /** "Camp Ends: ~23s (est. 18-29s)" at {@code now}, or "" when there is no camp to predict. */
    static synchronized String text(long now) {
        if (doorMs == 0L || done || endMs == 0L) {
            return "";
        }
        long sec = Math.max(0L, (endMs - now + 500L) / 1000L);
        long lo = Math.max(0L, (lowMs - now + 500L) / 1000L);
        long hi = Math.max(lo, (highMs - now + 500L) / 1000L);
        long key = sec << 40 | lo << 20 | hi;
        if (key != textKey) {
            textKey = key;
            text = left == 0 ? "Camp Ends: any second" : String.format(Locale.ROOT, "Camp Ends: ~%ds (est. %d-%ds)", sec, lo, hi);
        }
        return text;
    }

    private static final HudElement HUD = new BasicHud("watcher_end", "Watcher End Prediction", 4, 160) {
        @Override
        public int width() {
            return 150;
        }

        @Override
        public int height() {
            return 10;
        }

        @Override
        public boolean isEnabledInSettings() {
            WatcherHelperConfig cfg = WatcherHelperConfig.getInstance();
            return cfg.getEnabledRaw() && cfg.isPredictEnd();
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y) {
            boolean preview = HudVisibility.editorOpen();
            if (!preview && (HudVisibility.hidesHud() || !DungeonState.isInDungeon())) {
                return;
            }
            String s = preview ? "Camp Ends: ~23s (est. 18-29s)" : text(System.currentTimeMillis());
            if (s.isEmpty()) {
                return;
            }
            HudSeen.markDrawn(id());
            Minecraft client = Minecraft.getInstance();
            int colon = s.indexOf(':') + 1;
            graphics.text(client.font, s.substring(0, colon), x, y, ThemeAccent.onDark(ThemeAccent.accent(0xFF000000 | ModChat.ORANGE)), true);
            graphics.text(client.font, s.substring(colon), x + com.killer560.hub.compat.McRender.textWidth(client.font, s.substring(0, colon)), y, 0xFFFFFFFF, true);
        }
    };
}
